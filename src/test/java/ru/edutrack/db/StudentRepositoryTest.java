package ru.edutrack.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.edutrack.importer.StudentCsvParser;
import ru.edutrack.model.Student;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет сохранность ID студентов при повторном импорте и замене списка. */
class StudentRepositoryTest {
    @TempDir Path dir;
    private Database database;
    private StudentRepository repository;

    /** Создаёт временную SQLite-базу для каждого теста. */
    @BeforeEach void init() throws Exception {
        database = new Database(dir.resolve("students.db"));
        database.initialize();
        try (Connection c = database.open(); Statement s = c.createStatement()) {
            s.executeUpdate("INSERT INTO study_groups(name) VALUES ('ИБ-2515')");
        }
        repository = new StudentRepository(database);
    }

    /** Первый список можно записать только в пустую группу. */
    @Test void newListImportsIntoEmptyGroup() throws Exception {
        var result = repository.importStudents(1, csv("Иванов Иван", "Петрова Анна"),
                StudentRepository.ImportMode.NEW_LIST);
        assertEquals(2, result.added());
        assertEquals(2, repository.findStudents(1, false).size());
    }

    /** Новый список не может незаметно перезаписать существующих студентов. */
    @Test void newListRejectsOccupiedGroupWithoutChanges() throws Exception {
        repository.importStudents(1, csv("Иванов Иван"), StudentRepository.ImportMode.ADD);
        assertThrows(IllegalArgumentException.class, () -> repository.importStudents(1,
                csv("Петрова Анна"), StudentRepository.ImportMode.NEW_LIST));
        assertEquals("Иванов Иван", repository.findStudents(1, false).getFirst().fullName());
    }

    /** Архивные студенты тоже означают, что группа уже не пустая. */
    @Test void newListRejectsGroupWithArchivedStudents() throws Exception {
        repository.importStudents(1, csv("Иванов Иван", "Петрова Анна"), StudentRepository.ImportMode.ADD);
        markLegacyInactive("Иванов Иван");
        assertThrows(IllegalArgumentException.class, () -> repository.importStudents(1,
                csv("Сидоров Максим"), StudentRepository.ImportMode.NEW_LIST));
        assertEquals(2, repository.findStudents(1, true).size());
    }

    /** Добавление не архивирует ранее существующих студентов. */
    @Test void addPreservesOldStudents() throws Exception {
        repository.importStudents(1, csv("Иванов Иван", "Петрова Анна"), StudentRepository.ImportMode.ADD);
        var result = repository.importStudents(1, csv("Петрова Анна", "Сидоров Максим"),
                StudentRepository.ImportMode.ADD);
        assertEquals(1, result.added());
        assertEquals(1, result.unchanged());
        assertEquals(3, repository.findStudents(1, false).size());
    }

    /** Повторный импорт старой неактивной записи сохраняет её ID. */
    @Test void addRestoresLegacyRecordWithSameId() throws Exception {
        repository.importStudents(1, csv("Иванов Иван", "Петрова Анна"), StudentRepository.ImportMode.ADD);
        Student original = repository.findStudents(1, false).stream()
                .filter(s -> s.fullName().equals("Иванов Иван")).findFirst().orElseThrow();
        markLegacyInactive("Иванов Иван");
        assertEquals(1, repository.findStudents(1, false).size());
        assertEquals(2, repository.findStudents(1, true).size());
        var restored = repository.importStudents(1, csv("Иванов Иван"), StudentRepository.ImportMode.ADD);
        assertEquals(1, restored.restored());
        Student after = repository.findStudents(1, false).stream()
                .filter(s -> s.fullName().equals("Иванов Иван")).findFirst().orElseThrow();
        assertEquals(original.id(), after.id());
    }

    /** Полная замена физически удаляет старые записи и создаёт резервную копию. */
    @Test void fullReplaceDeletesOldRowsAndBacksUpDatabase() throws Exception {
        repository.importStudents(1, csv("Иванов Иван", "Петрова Анна"), StudentRepository.ImportMode.ADD);
        long oldId = repository.findStudents(1, false).stream()
                .filter(student -> student.fullName().equals("Иванов Иван"))
                .findFirst().orElseThrow().id();

        var result = repository.importStudents(1, csv("Иванов Иван", "Сидоров Максим"),
                StudentRepository.ImportMode.FULL_REPLACE);
        assertEquals(2, result.deleted());
        assertEquals(2, result.added());
        assertNotNull(result.backupPath());
        assertTrue(java.nio.file.Files.isRegularFile(Path.of(result.backupPath())));
        assertEquals(2, repository.findStudents(1, true).size());
        assertFalse(repository.findStudents(1, true).stream().anyMatch(s -> s.id() == oldId));
        assertFalse(repository.findStudents(1, true).stream()
                .anyMatch(s -> s.fullName().equals("Петрова Анна")));

        // В резервной копии присутствует прежний список студентов.
        Database backup = new Database(Path.of(result.backupPath()));
        assertEquals(2, new StudentRepository(backup).findStudents(1, true).size());
    }

    /** Полная замена не затрагивает студентов других групп. */
    @Test void fullReplaceOnlyChangesSelectedGroup() throws Exception {
        try (Connection c = database.open(); Statement s = c.createStatement()) {
            s.executeUpdate("INSERT INTO study_groups(name) VALUES ('ИБ-2516')");
        }
        repository.importStudents(1, csv("Иванов Иван"), StudentRepository.ImportMode.ADD);
        repository.importStudents(2, csv("Сидоров Максим"), StudentRepository.ImportMode.ADD);
        repository.importStudents(1, csv("Петрова Анна"), StudentRepository.ImportMode.FULL_REPLACE);
        assertEquals("Сидоров Максим", repository.findStudents(2, false).getFirst().fullName());
        assertEquals("Петрова Анна", repository.findStudents(1, false).getFirst().fullName());
    }

    /** Если внешние ключи запрещают удаление, список не меняется даже частично. */
    @Test void fullReplaceRollsBackWhenStudentIsReferenced() throws Exception {
        repository.importStudents(1, csv("Иванов Иван"), StudentRepository.ImportMode.ADD);
        long id = repository.findStudents(1, false).getFirst().id();
        try (Connection c = database.open(); Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE protected_results (" +
                    "student_id INTEGER NOT NULL REFERENCES students(id) ON DELETE RESTRICT)");
            s.executeUpdate("INSERT INTO protected_results(student_id) VALUES (" + id + ")");
        }
        assertThrows(java.sql.SQLException.class, () -> repository.importStudents(1,
                csv("Петрова Анна"), StudentRepository.ImportMode.FULL_REPLACE));
        assertEquals(1, repository.findStudents(1, true).size());
        assertEquals("Иванов Иван", repository.findStudents(1, true).getFirst().fullName());
    }

    /** Ошибочный список не приводит к частичной записи. */
    @Test void invalidInputIsRejectedBeforeWriting() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> repository.importStudents(1,
                csv("Иванов Иван", "Иванов Иван"), StudentRepository.ImportMode.ADD));
        assertTrue(repository.findStudents(1, true).isEmpty());
    }

    /** Нельзя импортировать данные в несуществующую группу. */
    @Test void groupMustExist() throws Exception {
        assertThrows(java.sql.SQLException.class,
                () -> repository.importStudents(99, csv("Иванов Иван"), StudentRepository.ImportMode.ADD));
        assertTrue(repository.findStudents(1, true).isEmpty());
    }

    /** Обновление старой БД сохраняет студентов и добавляет active=1. */
    @Test void migratesOldStudentSchema() throws Exception {
        Path oldFile = dir.resolve("legacy.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + oldFile);
             Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE students (id INTEGER PRIMARY KEY, group_id INTEGER, " +
                    "full_name TEXT NOT NULL, UNIQUE(group_id, full_name))");
            s.executeUpdate("INSERT INTO students(id,group_id,full_name) VALUES (42,1,'Иванов Иван')");
        }
        Database migrated = new Database(oldFile);
        migrated.initialize();
        var students = new StudentRepository(migrated).findStudents(1, false);
        assertEquals(1, students.size());
        assertEquals(42, students.getFirst().id());
        assertTrue(students.getFirst().active());
    }

    /** Обновление старой базы возвращает студента в список с прежним ID. */
    @Test void migrationRestoresStudentWithSameId() throws Exception {
        repository.importStudents(1, csv("Иванов Иван", "Петрова Анна"), StudentRepository.ImportMode.ADD);
        Student ivanov = repository.findStudents(1, false).stream()
                .filter(s -> s.fullName().equals("Иванов Иван")).findFirst().orElseThrow();
        markLegacyInactive("Иванов Иван");
        assertEquals(1, repository.findStudents(1, false).size());
        assertEquals(2, repository.findStudents(1, true).size());
        database.initialize();
        assertEquals(ivanov.id(), repository.findStudents(1, false).stream()
                .filter(s -> s.fullName().equals("Иванов Иван")).findFirst().orElseThrow().id());
        assertEquals(2, repository.findStudents(1, false).size());
    }

    /** При поиске не возвращает студентов других групп. */
    @Test void findStudentsDoesNotMixGroups() throws Exception {
        repository.importStudents(1, csv("Иванов Иван"), StudentRepository.ImportMode.ADD);
        long id = repository.findStudents(1, false).getFirst().id();
        assertTrue(repository.findStudents(999, true).isEmpty());
        assertEquals(id, repository.findStudents(1, false).getFirst().id());
        assertTrue(repository.findStudents(1, false).getFirst().active());
    }

    /** Удаление одного студента не затрагивает остальных и оставляет резервную копию. */
    @Test void deletionOfOneStudentKeepsOthersAndMakesBackup() throws Exception {
        repository.importStudents(1, csv("Иванов Иван", "Петрова Анна"), StudentRepository.ImportMode.ADD);
        Student ivanov = repository.findStudents(1, false).stream()
                .filter(s -> s.fullName().equals("Иванов Иван")).findFirst().orElseThrow();
        var result = repository.deleteStudent(1, ivanov.id());
        assertTrue(java.nio.file.Files.isRegularFile(Path.of(result.backupPath())));
        assertEquals(1, repository.findStudents(1, true).size());
        assertEquals("Петрова Анна", repository.findStudents(1, false).getFirst().fullName());
        Database backup = new Database(Path.of(result.backupPath()));
        assertEquals(2, new StudentRepository(backup).findStudents(1, true).size());
    }

    /** Защита внешними ключами блокирует удаление студента с учебной историей. */
    @Test void cannotDeleteReferencedStudent() throws Exception {
        repository.importStudents(1, csv("Иванов Иван"), StudentRepository.ImportMode.ADD);
        long id = repository.findStudents(1, false).getFirst().id();
        try (Connection c = database.open(); Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE protected_history (" +
                    "student_id INTEGER NOT NULL REFERENCES students(id) ON DELETE RESTRICT)");
            s.executeUpdate("INSERT INTO protected_history(student_id) VALUES (" + id + ")");
        }
        assertThrows(java.sql.SQLException.class, () -> repository.deleteStudent(1, id));
        assertEquals(1, repository.findStudents(1, true).size());
    }

    /** Удаление с чужим group_id запрещено и резервная копия не создаётся. */
    @Test void cannotDeleteFromWrongGroup() throws Exception {
        repository.importStudents(1, csv("Иванов Иван"), StudentRepository.ImportMode.ADD);
        long id = repository.findStudents(1, false).getFirst().id();
        assertThrows(java.sql.SQLException.class, () -> repository.deleteStudent(999, id));
        assertEquals(1, repository.findStudents(1, true).size());
    }

    /** Ручное добавление и переименование применяются одним сохранением. */
    @Test void manualRosterSavesSeveralOperationsTogether() throws Exception {
        repository.importStudents(1, csv("Иванов Иван", "Петрова Анна"), StudentRepository.ImportMode.ADD);
        var before = repository.findStudents(1, true);
        var original = before.stream().map(s -> new StudentRepository.RosterEntry(
                s.id(), s.fullName(), s.active())).toList();
        var desired = new java.util.ArrayList<>(original);
        var ivanov = desired.stream().filter(row -> row.fullName().equals("Иванов Иван"))
                .findFirst().orElseThrow();
        var petrova = desired.stream().filter(row -> row.fullName().equals("Петрова Анна"))
                .findFirst().orElseThrow();
        desired.remove(ivanov);
        desired.remove(petrova);
        desired.add(new StudentRepository.RosterEntry(ivanov.id(), "Иванов Иван Иванович", true));
        desired.add(petrova);
        desired.add(new StudentRepository.RosterEntry(null, "Сидоров Максим", true));
        var result = repository.saveManualRoster(1, original, desired);
        assertEquals(1, result.added());
        assertEquals(1, result.updated());
        assertEquals(0, result.deleted());
        assertEquals(3, repository.findStudents(1, true).size());
        assertEquals(3, repository.findStudents(1, false).size());
        assertTrue(repository.findStudents(1, true).stream()
                .anyMatch(s -> s.id() == ivanov.id() && s.active() &&
                        s.fullName().equals("Иванов Иван Иванович")));
    }

    /** Удаление через сохранение создаёт резервную копию и не влияет на другую группу. */
    @Test void manualRosterDeletesOnlyChosenGroupWithBackup() throws Exception {
        try (Connection c = database.open(); Statement s = c.createStatement()) {
            s.executeUpdate("INSERT INTO study_groups(name) VALUES ('ИБ-2516')");
        }
        repository.importStudents(1, csv("Иванов Иван", "Петрова Анна"), StudentRepository.ImportMode.ADD);
        repository.importStudents(2, csv("Кузнецова Елена"), StudentRepository.ImportMode.ADD);
        var original = repository.findStudents(1, true).stream()
                .map(s -> new StudentRepository.RosterEntry(s.id(), s.fullName(), s.active())).toList();
        var keep = original.stream().filter(s -> s.fullName().equals("Петрова Анна")).toList();
        var result = repository.saveManualRoster(1, original, keep);
        assertEquals(1, result.deleted());
        assertTrue(java.nio.file.Files.isRegularFile(Path.of(result.backupPath())));
        assertEquals(1, repository.findStudents(1, true).size());
        assertEquals(1, repository.findStudents(2, true).size());
    }

    /** Старая версия списка не перезаписывает изменения, сделанные позднее. */
    @Test void manualRosterRejectsStaleSnapshot() throws Exception {
        repository.importStudents(1, csv("Иванов Иван"), StudentRepository.ImportMode.ADD);
        var original = repository.findStudents(1, true).stream()
                .map(s -> new StudentRepository.RosterEntry(s.id(), s.fullName(), s.active())).toList();
        repository.importStudents(1, csv("Петрова Анна"), StudentRepository.ImportMode.ADD);
        var wanted = new java.util.ArrayList<>(original);
        wanted.add(new StudentRepository.RosterEntry(null, "Сидоров Максим", true));
        assertThrows(SQLException.class, () -> repository.saveManualRoster(1, original, wanted));
        assertEquals(2, repository.findStudents(1, true).size());
    }

    /** При ошибке внешнего ключа другие изменения из черновика откатываются. */
    @Test void manualRosterRollsBackOnProtectedDelete() throws Exception {
        repository.importStudents(1, csv("Иванов Иван"), StudentRepository.ImportMode.ADD);
        var original = repository.findStudents(1, true).stream()
                .map(s -> new StudentRepository.RosterEntry(s.id(), s.fullName(), s.active())).toList();
        long studentId = original.getFirst().id();
        try (Connection c = database.open(); Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE protected_history (" +
                    "student_id INTEGER NOT NULL REFERENCES students(id) ON DELETE RESTRICT)");
            s.executeUpdate("INSERT INTO protected_history(student_id) VALUES (" + studentId + ")");
        }
        var wanted = List.of(new StudentRepository.RosterEntry(null, "Петрова Анна", true));
        assertThrows(SQLException.class, () -> repository.saveManualRoster(1, original, wanted));
        assertEquals(1, repository.findStudents(1, true).size());
        assertEquals("Иванов Иван", repository.findStudents(1, true).getFirst().fullName());
    }

    /** Дублирующееся ФИО отвергается до записи в SQL. */
    @Test void manualRosterRejectsDuplicateNamesCaseInsensitive() throws Exception {
        var wanted = List.of(
                new StudentRepository.RosterEntry(null, "Иванов Иван", true),
                new StudentRepository.RosterEntry(null, "иванов иван", false));
        assertThrows(IllegalArgumentException.class,
                () -> repository.saveManualRoster(1, List.of(), wanted));
        assertTrue(repository.findStudents(1, true).isEmpty());
    }

    /** Имитирует запись из старой базы, где существовало архивирование. */
    private void markLegacyInactive(String name) throws SQLException {
        try (Connection c = database.open();
             var statement = c.prepareStatement("UPDATE students SET active = 0 WHERE group_id = 1 AND full_name = ?")) {
            statement.setString(1, name);
            assertEquals(1, statement.executeUpdate());
        }
    }

    /** Создаёт записи для тестов импорта. */
    private List<StudentCsvParser.CsvStudent> csv(String... names) {
        var result = new java.util.ArrayList<StudentCsvParser.CsvStudent>();
        for (int i = 0; i < names.length; i++) result.add(new StudentCsvParser.CsvStudent(i + 2, names[i]));
        return result;
    }
}

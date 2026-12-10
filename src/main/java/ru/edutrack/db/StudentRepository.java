package ru.edutrack.db;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import ru.edutrack.importer.StudentCsvParser;
import ru.edutrack.model.Student;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Хранит студентов и безопасно импортирует проверенный CSV в учебную группу. */
public final class StudentRepository {
    private static final Logger LOGGER = LogManager.getLogger(StudentRepository.class);
    private final Database database;

    /** Способ применения импортируемого списка. */
    public enum ImportMode { ADD, FULL_REPLACE, NEW_LIST }

    /**
     * Результаты импорта списка студентов.
     * @param added число добавленных записей
     * @param restored число восстановленных записей
     * @param unchanged число неизменённых записей
     * @param deleted число удалённых записей
     * @param backupPath путь к резервной копии или null при её отсутствии
     */
    public record ImportResult(int added, int restored, int unchanged,
                               int deleted, String backupPath) {}

    /**
     * Создаёт объект доступа к данным.
     * @param database инициализированная база SQLite
     */
    public StudentRepository(Database database) {
        this.database = Objects.requireNonNull(database);
    }

    /**
     * Возвращает студентов группы; архивные записи при необходимости скрываются.
     * @param groupId идентификатор учебной группы
     * @param includeArchived признак включения прежних архивных записей
     * @return список студентов
     * @throws SQLException при ошибке SQLite
     */
    public List<Student> findStudents(long groupId, boolean includeArchived) throws SQLException {
        String sql = "SELECT id, group_id, full_name, active FROM students " +
                "WHERE group_id = ? " + (includeArchived ? "" : "AND active = 1 ") +
                "ORDER BY full_name";
        List<Student> students = new ArrayList<>();
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, groupId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    students.add(new Student(rows.getLong("id"), rows.getLong("group_id"),
                            rows.getString("full_name"), rows.getInt("active") == 1));
                }
            }
        }
        return students;
    }

    /**
     * Импортирует полностью проверенный список одной транзакцией.
     * В FULL_REPLACE прежние записи удаляются после создания резервной копии SQLite.
     * В NEW_LIST допускается только первоначальное заполнение пустой группы.
     * @throws SQLException при неверной группе, дубликатах БД или ошибке SQLite
     * @param groupId идентификатор учебной группы
     * @param csv результат предварительной проверки CSV
     * @param mode выбранный режим импорта
     * @return результат импорта
     */
    public ImportResult importStudents(long groupId, List<StudentCsvParser.CsvStudent> csv,
                                       ImportMode mode) throws SQLException {
        Objects.requireNonNull(csv, "csv");
        Objects.requireNonNull(mode, "mode");
        validateImport(csv);
        String backupPath = backupForImport(groupId, mode);

        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                ImportResult result = applyImport(connection, groupId, csv, mode, backupPath);
                connection.commit();
                LOGGER.info("Импорт списка студентов завершён");
                return result;
            } catch (SQLException | RuntimeException exception) {
                Database.rollback(connection, exception);
                throw exception;
            }
        }
    }

    /**
     * Проверяет размер списка и отсутствие повторяющихся имён.
     * @param csv результат предварительной проверки CSV
     */
    private void validateImport(List<StudentCsvParser.CsvStudent> csv) {
        if (csv.isEmpty()) throw new IllegalArgumentException("CSV должен содержать хотя бы одного студента.");
        if (csv.size() > 2_000) throw new IllegalArgumentException("Не более 2000 студентов за один импорт.");
        Set<String> names = new HashSet<>();
        for (StudentCsvParser.CsvStudent row : csv) {
            String normalized = StudentCsvParser.normalizeName(row.name());
            if (!names.add(key(normalized))) {
                throw new IllegalArgumentException("Повторяющееся ФИО: " + normalized);
            }
        }
    }

    /**
     * Создаёт резервную копию только перед полной заменой.
     * @param groupId идентификатор учебной группы
     * @param mode выбранный режим импорта
     * @return путь к резервной копии или null, если копия не требуется
     * @throws SQLException при ошибке SQLite
     */
    private String backupForImport(long groupId, ImportMode mode) throws SQLException {
        // Резервная копия создаётся ДО транзакции с удалением, а не после неё.
        // Если база недоступна для резервного копирования, полную замену запрещаем.
        String backupPath = null;
        if (mode == ImportMode.FULL_REPLACE) {
            try (Connection inspection = database.open()) {
                if (!groupExists(inspection, groupId)) {
                    throw new SQLException("Выбранная учебная группа не существует.");
                }
            }
            backupPath = database.createBackup().toString();
        }
        return backupPath;
    }

    /**
     * Применяет выбранный режим внутри уже открытой транзакции.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param csv результат предварительной проверки CSV
     * @param mode выбранный режим импорта
     * @param backupPath путь к резервной копии
     * @return результат импорта
     * @throws SQLException при ошибке SQLite
     */
    private ImportResult applyImport(Connection connection, long groupId,
                                     List<StudentCsvParser.CsvStudent> csv, ImportMode mode,
                                     String backupPath) throws SQLException {
        if (!groupExists(connection, groupId)) {
            throw new SQLException("Выбранная учебная группа не существует.");
        }
        Map<String, Student> existing = readExisting(connection, groupId);
        // Проверяем внутри транзакции: нельзя перезаписать существующий список
        // под видом его первоначального создания.
        if (mode == ImportMode.NEW_LIST && !existing.isEmpty()) {
            throw new IllegalArgumentException("В этой группе уже есть студенты. " +
                    "Выберите добавление или замену списка.");
        }
        int deleted = 0;
        if (mode == ImportMode.FULL_REPLACE) {
            deleteHistory(connection, groupId, null);
            try (PreparedStatement remove = connection.prepareStatement(
                    "DELETE FROM students WHERE group_id = ?")) {
                remove.setLong(1, groupId);
                deleted = remove.executeUpdate();
            }
            existing.clear();
        }
        return writeImportedStudents(connection, groupId, csv, existing, deleted, backupPath);
    }

    /**
     * Добавляет новые записи и восстанавливает старые при повторном импорте.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param csv результат предварительной проверки CSV
     * @param existing существующие записи
     * @param deleted число удалённых записей
     * @param backupPath путь к резервной копии
     * @return результат импорта
     * @throws SQLException при ошибке SQLite
     */
    private ImportResult writeImportedStudents(Connection connection, long groupId,
                                             List<StudentCsvParser.CsvStudent> csv, Map<String, Student> existing,
                                             int deleted, String backupPath) throws SQLException {
        int added = 0;
        int restored = 0;
        int unchanged = 0;
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO students(group_id, full_name, active) VALUES (?, ?, 1)");
             PreparedStatement restore = connection.prepareStatement(
                     "UPDATE students SET active = 1 WHERE id = ?")) {
            for (StudentCsvParser.CsvStudent row : csv) {
                String name = StudentCsvParser.normalizeName(row.name());
                Student present = existing.get(key(name));
                if (present == null) {
                    insert.setLong(1, groupId);
                    insert.setString(2, name);
                    insert.executeUpdate();
                    added++;
                } else if (!present.active()) {
                    restore.setLong(1, present.id());
                    restore.executeUpdate();
                    restored++;
                } else {
                    unchanged++;
                }
            }
        }
        return new ImportResult(added, restored, unchanged, deleted, backupPath);
    }

    /**
     * Результат удаления студента.
     * @param backupPath путь к резервной копии или null при её отсутствии
     */
    public record DeleteResult(String backupPath) {}

    /**
     * Окончательно удаляет отдельного студента только из указанной группы.
     * Перед удалением обязательно создаёт резервную копию всей базы.
     * Удаляет также отметки посещаемости и результаты защит этого студента.
     * @param groupId ID группы
     * @param studentId ID удаляемого студента
     * @return путь к резервной копии
     * @throws SQLException при отсутствии студента или ошибке БД
     */
    public DeleteResult deleteStudent(long groupId, long studentId) throws SQLException {
        if (groupId <= 0 || studentId <= 0) throw new IllegalArgumentException("Некорректный ID.");
        try (Connection checkConnection = database.open();
             PreparedStatement check = checkConnection.prepareStatement(
                     "SELECT 1 FROM students WHERE id = ? AND group_id = ?")) {
            check.setLong(1, studentId);
            check.setLong(2, groupId);
            try (ResultSet rows = check.executeQuery()) {
                if (!rows.next()) throw new SQLException("Студент не найден в выбранной группе.");
            }
        }
        String backupPath = database.createBackup("student_delete").toString();
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try (PreparedStatement remove = connection.prepareStatement(
                    "DELETE FROM students WHERE id = ? AND group_id = ?")) {
                deleteHistory(connection, groupId, studentId);
                remove.setLong(1, studentId);
                remove.setLong(2, groupId);
                if (remove.executeUpdate() != 1) {
                    throw new SQLException("Студент уже удалён или перемещён в другую группу.");
                }
                connection.commit();
                LOGGER.info("Студент удалён");
                return new DeleteResult(backupPath);
            } catch (SQLException | RuntimeException exception) {
                Database.rollback(connection, exception);
                throw exception;
            }
        }
    }

    /**
     * Запись редактируемого состава группы.
     * @param id идентификатор сохранённой записи или null для новой записи
     * @param fullName ФИО студента
     * @param active признак активной записи для совместимости со старой базой
     */
    public record RosterEntry(Long id, String fullName, boolean active) {}

    /**
     * Итоги сохранения состава группы.
     * @param added число добавленных записей
     * @param updated число обновлённых записей
     * @param deleted число удалённых записей
     * @param backupPath путь к резервной копии или null при её отсутствии
     */
    public record RosterSaveResult(int added, int updated, int deleted, String backupPath) {}

    /**
     * Атомарно применяет ручные изменения списка одной группы.
     * Проверяет, что база не изменена параллельно со времени открытия черновика.
     * При наличии удалений сначала создаёт резервную копию.
     * @param groupId выбранная группа
     * @param original снимок состава группы при открытии редактирования
     * @param desired желаемый состав; пропущенные прежние ID будут удалены
     * @return результат сохранения состава группы
     * @throws SQLException при ошибке SQLite
     */
    public RosterSaveResult saveManualRoster(long groupId, List<RosterEntry> original,
                                             List<RosterEntry> desired) throws SQLException {
        if (groupId <= 0) throw new IllegalArgumentException("Сначала выберите учебную группу.");
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(desired, "desired");
        if (desired.size() > 2_000) throw new IllegalArgumentException("Не более 2000 студентов в группе.");

        Map<Long, RosterEntry> expected = indexOriginalRoster(original);
        Set<Long> kept = new HashSet<>();
        List<RosterEntry> normalized = normalizeRoster(desired, expected, kept);
        Set<Long> deletedIds = new HashSet<>(expected.keySet());
        deletedIds.removeAll(kept);

        String backupPath = null;
        if (!deletedIds.isEmpty()) backupPath = database.createBackup("manual_student_delete").toString();
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                verifyRoster(connection, groupId, expected);
                removeRosterEntries(connection, groupId, deletedIds);
                int updated = prepareRosterUpdates(connection, groupId, normalized, expected);
                int added = writeRosterEntries(connection, groupId, normalized, expected);
                connection.commit();
                LOGGER.info("Изменения списка студентов сохранены");
                return new RosterSaveResult(added, updated, deletedIds.size(), backupPath);
            } catch (SQLException | RuntimeException exception) {
                Database.rollback(connection, exception);
                throw exception;
            }
        }
    }

    /**
     * Индексирует исходные записи по идентификаторам.
     * @param original исходный сохранённый снимок
     * @return карта данных, сформированная описанной операцией
     */
    private Map<Long, RosterEntry> indexOriginalRoster(List<RosterEntry> original) {
        Map<Long, RosterEntry> expected = new HashMap<>();
        for (RosterEntry entry : original) {
            if (entry.id() == null || entry.id() <= 0 || expected.putIfAbsent(entry.id(), entry) != null) {
                throw new IllegalArgumentException("Некорректный исходный список студентов.");
            }
        }
        return expected;
    }

    /**
     * Проверяет имена и идентификаторы желаемого состава.
     * @param desired желаемое состояние после внесения изменений
     * @param expected исходное ожидаемое состояние данных
     * @param kept число сохранённых записей
     * @return список записей состава группы
     */
    private List<RosterEntry> normalizeRoster(List<RosterEntry> desired,
                                              Map<Long, RosterEntry> expected, Set<Long> kept) {
        Set<String> names = new HashSet<>();
        List<RosterEntry> normalized = new ArrayList<>();
        for (RosterEntry entry : desired) {
            String name = StudentCsvParser.normalizeName(entry.fullName());
            if (!names.add(key(name))) {
                throw new IllegalArgumentException("В списке повторяется ФИО: " + name);
            }
            if (entry.id() != null) {
                if (!expected.containsKey(entry.id()) || !kept.add(entry.id())) {
                    throw new IllegalArgumentException("В списке есть посторонний или повторный ID студента.");
                }
            }
            normalized.add(new RosterEntry(entry.id(), name, entry.active()));
        }
        return normalized;
    }

    /**
     * Проверяет наличие группы и актуальность исходного снимка.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param expected исходное ожидаемое состояние данных
     * @throws SQLException при ошибке SQLite
     */
    private void verifyRoster(Connection connection, long groupId,
                              Map<Long, RosterEntry> expected) throws SQLException {
        if (!groupExists(connection, groupId)) {
            throw new SQLException("Выбранная учебная группа больше не существует.");
        }
        Map<Long, RosterEntry> actual = new HashMap<>();
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT id, full_name, active FROM students WHERE group_id = ?")) {
            query.setLong(1, groupId);
            try (ResultSet result = query.executeQuery()) {
                while (result.next()) {
                    long id = result.getLong("id");
                    actual.put(id, new RosterEntry(id, result.getString("full_name"),
                            result.getInt("active") == 1));
                }
            }
        }
        if (!actual.equals(expected)) {
            throw new SQLException("Список изменился в другом окне. " +
                    "Обновите данные и повторите редактирование.");
        }
    }

    /**
     * Удаляет отметки и защиты выбранного студента или всех студентов группы.
     * @param connection соединение с открытой транзакцией
     * @param groupId идентификатор группы
     * @param studentId идентификатор студента, null для всей группы
     * @throws SQLException при ошибке SQLite
     */
    static void deleteHistory(Connection connection, long groupId, Long studentId) throws SQLException {
        String selection = "SELECT id FROM students WHERE group_id = ?";
        if (studentId != null) selection += " AND id = ?";
        // Названия таблиц и условие заданы в коде; идентификаторы передаются параметрами.
        for (String table : List.of("attendance_marks", "practical_work_defenses")) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM " + table + " WHERE student_id IN (" + selection + ")")) {
                statement.setLong(1, groupId);
                if (studentId != null) statement.setLong(2, studentId);
                statement.executeUpdate();
            }
        }
    }

    /**
     * Удаляет исключённых студентов и их учебные результаты внутри транзакции.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param deletedIds идентификаторы удаляемых записей
     * @throws SQLException при ошибке SQLite
     */
    private void removeRosterEntries(Connection connection, long groupId,
                                     Set<Long> deletedIds) throws SQLException {
        try (PreparedStatement remove = connection.prepareStatement(
                "DELETE FROM students WHERE id = ? AND group_id = ?")) {
            for (Long id : deletedIds) {
                deleteHistory(connection, groupId, id);
                remove.setLong(1, id);
                remove.setLong(2, groupId);
                if (remove.executeUpdate() != 1) throw new SQLException("Не удалось удалить студента " + id);
            }
        }
    }

    /**
     * Присваивает временные имена изменяемым записям.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param normalized нормализованные данные
     * @param expected исходное ожидаемое состояние данных
     * @return число изменяемых существующих записей
     * @throws SQLException при ошибке SQLite
     */
    private int prepareRosterUpdates(Connection connection, long groupId,
                                     List<RosterEntry> normalized, Map<Long, RosterEntry> expected) throws SQLException {
        // Временные уникальные имена позволяют безопасно поменять два ФИО местами.
        int updated = 0;
        for (RosterEntry entry : normalized) {
            if (entry.id() == null) continue;
            RosterEntry old = expected.get(entry.id());
            if (!old.equals(entry)) {
                try (PreparedStatement temporary = connection.prepareStatement(
                        "UPDATE students SET full_name = ? WHERE id = ? AND group_id = ?")) {
                    temporary.setString(1, "__edutrack_edit_" + entry.id() + "_" + System.nanoTime());
                    temporary.setLong(2, entry.id());
                    temporary.setLong(3, groupId);
                    temporary.executeUpdate();
                }
                updated++;
            }
        }
        return updated;
    }

    /**
     * Записывает новые и обновлённые записи.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param normalized нормализованные данные
     * @param expected исходное ожидаемое состояние данных
     * @return число добавленных студентов
     * @throws SQLException при ошибке SQLite
     */
    private int writeRosterEntries(Connection connection, long groupId,
                                   List<RosterEntry> normalized, Map<Long, RosterEntry> expected) throws SQLException {
        int added = 0;
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE students SET full_name = ?, active = ? WHERE id = ? AND group_id = ?");
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO students(group_id, full_name, active) VALUES (?, ?, ?)")) {
            for (RosterEntry entry : normalized) {
                if (entry.id() == null) {
                    insert.setLong(1, groupId);
                    insert.setString(2, entry.fullName());
                    insert.setInt(3, entry.active() ? 1 : 0);
                    insert.executeUpdate();
                    added++;
                } else if (!expected.get(entry.id()).equals(entry)) {
                    update.setString(1, entry.fullName());
                    update.setInt(2, entry.active() ? 1 : 0);
                    update.setLong(3, entry.id());
                    update.setLong(4, groupId);
                    if (update.executeUpdate() != 1) throw new SQLException("Не удалось обновить студента.");
                }
            }
        }
        return added;
    }

    /**
     * Проверяет наличие выбранной группы перед импортом.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @return true, если группа существует
     * @throws SQLException при ошибке SQLite
     */
    private boolean groupExists(Connection connection, long groupId) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT 1 FROM study_groups WHERE id = ?")) {
            query.setLong(1, groupId);
            try (ResultSet result = query.executeQuery()) {
                return result.next();
            }
        }
    }

    /**
     * Читает и контролирует уникальность ФИО с учётом Unicode-регистра.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @return карта данных, сформированная описанной операцией
     * @throws SQLException при ошибке SQLite
     */
    private Map<String, Student> readExisting(Connection connection, long groupId) throws SQLException {
        Map<String, Student> result = new HashMap<>();
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT id, full_name, active FROM students WHERE group_id = ?")) {
            query.setLong(1, groupId);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Student student = new Student(rows.getLong("id"), groupId,
                            rows.getString("full_name"), rows.getInt("active") == 1);
                    if (result.putIfAbsent(key(student.fullName()), student) != null) {
                        throw new SQLException("В базе обнаружены дубликаты ФИО с разным регистром. " +
                                "Исправьте их перед импортом.");
                    }
                }
            }
        }
        return result;
    }

    /**
     * Ключ сравнения ФИО без различия регистра и лишних пробелов.
     * @param name ФИО студента
     * @return нормализованный ключ ФИО
     */
    private String key(String name) {
        return name.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}

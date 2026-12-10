package ru.edutrack.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.edutrack.importer.StudentCsvParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет удаление учебных данных и изоляцию групп. */
class DeletionHistoryTest {
    @TempDir Path dir;
    private Database database;
    private StudentRepository students;
    private CatalogRepository catalog;

    @BeforeEach void init() throws Exception {
        database = new Database(dir.resolve("test.db"));
        database.initialize();
        students = new StudentRepository(database);
        catalog = new CatalogRepository(database);
        try (Connection c = database.open(); Statement s = c.createStatement()) {
            s.executeUpdate("INSERT INTO study_groups(id,name) VALUES (1,'G1'),(2,'G2')");
            s.executeUpdate("INSERT INTO disciplines(id,name) VALUES (1,'Java')");
            s.executeUpdate("INSERT INTO group_disciplines(id,group_id,discipline_id) VALUES (1,1,1),(2,2,1)");
            s.executeUpdate("INSERT INTO students(id,group_id,full_name) VALUES (1,1,'Иванов Иван'),(2,1,'Петрова Анна'),(3,2,'Сидоров Максим')");
            s.executeUpdate("INSERT INTO practical_works(id,group_discipline_id,work_number,title) VALUES (1,1,1,'Работа'),(2,2,1,'Работа')");
            s.executeUpdate("INSERT INTO attendance_lessons(id,group_discipline_id,lesson_date) VALUES (1,1,'2026-11-01'),(2,2,'2026-11-01')");
            s.executeUpdate("INSERT INTO practical_work_defenses VALUES (1,1,'2026-11-02'),(1,2,'2026-11-03'),(2,3,'2026-11-04')");
            s.executeUpdate("INSERT INTO attendance_marks VALUES (1,1,'P'),(1,2,'A'),(2,3,'P')");
        }
    }

    @Test void deletesPopulatedGroupAndKeepsOtherGroup() throws Exception {
        catalog.deleteGroup(1);
        assertEquals(0, count("students", "group_id=1"));
        assertEquals(0, count("attendance_lessons", "group_discipline_id=1"));
        assertEquals(0, count("practical_works", "group_discipline_id=1"));
        assertEquals(0, count("group_disciplines", "group_id=1"));
        assertEquals(1, count("study_groups", "1=1"));
        assertEquals(1, count("disciplines", "1=1"));
        assertEquals(1, count("attendance_marks", "student_id=3"));
        assertEquals(1, count("practical_work_defenses", "student_id=3"));
        assertEquals(1, count("attendance_marks", "1=1"));
        assertEquals(1, count("practical_work_defenses", "1=1"));
        try (var paths = Files.list(dir.resolve("backups"))) {
            var backup = new Database(paths.findFirst().orElseThrow());
            assertEquals(2, new StudentRepository(backup).findStudents(1, true).size());
        }
    }

    @Test void deletesStudentHistoryThroughManualRoster() throws Exception {
        var original = students.findStudents(1, true).stream()
                .map(s -> new StudentRepository.RosterEntry(s.id(), s.fullName(), s.active())).toList();
        var desired = original.stream().filter(s -> s.id() != 1L).toList();
        var result = students.saveManualRoster(1, original, desired);
        assertEquals(1, result.deleted());
        assertTrue(Files.exists(Path.of(result.backupPath())));
        checkOneStudentRemoved();
    }

    @Test void deletesStudentWithResultsDirectly() throws Exception {
        var result = students.deleteStudent(1, 1);
        assertTrue(Files.exists(Path.of(result.backupPath())));
        checkOneStudentRemoved();
    }

    @Test void fullReplacementRemovesOldStudentHistoryButKeepsLessonsAndWorks() throws Exception {
        students.importStudents(1, List.of(new StudentCsvParser.CsvStudent(1, "Новый Студент")),
                StudentRepository.ImportMode.FULL_REPLACE);
        assertEquals(1, count("students", "group_id=1"));
        assertEquals(0, count("attendance_marks", "lesson_id=1"));
        assertEquals(0, count("practical_work_defenses", "work_id=1"));
        assertEquals(1, count("attendance_lessons", "id=1"));
        assertEquals(1, count("practical_works", "id=1"));
        assertEquals(1, count("attendance_marks", "student_id=3"));
        assertEquals(1, count("practical_work_defenses", "student_id=3"));
    }

    @Test void rollsBackGroupDeletionIfUnexpectedConstraintFails() throws Exception {
        try (Connection c = database.open(); Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE protected_group(group_id INTEGER REFERENCES study_groups(id) ON DELETE RESTRICT)");
            s.executeUpdate("INSERT INTO protected_group VALUES (1)");
        }
        assertThrows(SQLException.class, () -> catalog.deleteGroup(1));
        assertEquals(2, count("students", "group_id=1"));
        assertEquals(2, count("attendance_marks", "lesson_id=1"));
        assertEquals(2, count("practical_work_defenses", "work_id=1"));
        assertEquals(1, count("attendance_lessons", "id=1"));
        assertEquals(1, count("practical_works", "id=1"));
    }

    private void checkOneStudentRemoved() throws Exception {
        assertEquals(0, count("students", "id=1"));
        assertEquals(0, count("attendance_marks", "student_id=1"));
        assertEquals(0, count("practical_work_defenses", "student_id=1"));
        assertEquals(1, count("attendance_marks", "student_id=2"));
        assertEquals(1, count("practical_work_defenses", "student_id=2"));
        assertEquals(1, count("attendance_marks", "student_id=3"));
        assertEquals(1, count("practical_work_defenses", "student_id=3"));
        assertEquals(2, count("attendance_lessons", "1=1"));
        assertEquals(2, count("practical_works", "1=1"));
    }

    private int count(String table, String condition) throws SQLException {
        try (Connection c = database.open(); Statement s = c.createStatement();
             var rows = s.executeQuery("SELECT count(*) FROM " + table + " WHERE " + condition)) {
            return rows.next() ? rows.getInt(1) : -1;
        }
    }
}

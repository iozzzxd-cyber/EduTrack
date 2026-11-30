package ru.edutrack.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет сохранение посещаемости, ограничения и защиту истории. */
class AttendanceRepositoryTest {
    @TempDir Path directory;
    private Database database;
    private AttendanceRepository repo;

    @BeforeEach void prepare() throws Exception {
        database = new Database(directory.resolve("attendance.db"));
        database.initialize();
        try (Connection connection = database.open(); Statement sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO study_groups(name) VALUES ('ИБ-2515'), ('ИБ-2513')");
            sql.executeUpdate("INSERT INTO disciplines(name) VALUES ('Линукс'), ('Программирование')");
            sql.executeUpdate("INSERT INTO group_disciplines(group_id, discipline_id) VALUES (1, 1), (2, 1), (1, 2)");
            sql.executeUpdate("INSERT INTO students(group_id, full_name) VALUES (1, 'Иванов Иван'), (1, 'Петров Пётр'), (2, 'Сидоров Сергей')");
        }
        repo = new AttendanceRepository(database);
    }

    @Test void dateIsUniqueWithinGroupDiscipline() throws Exception {
        LocalDate date = LocalDate.now();
        var first = repo.addLesson(1, 1, date);
        assertEquals(date, repo.findLessons(1, 1).getFirst().date());
        assertThrows(SQLException.class, () -> repo.addLesson(1, 1, date));
        assertEquals(1, repo.findLessons(1, 1).size());
        assertTrue(repo.findLessons(2, 1).isEmpty());
        assertTrue(repo.findLessons(1, 2).isEmpty());
        assertNotEquals(0, first.id());
        assertDoesNotThrow(() -> repo.addLesson(2, 1, date));
    }

    @Test void savesMarksAndClearsSingleMarkToUnmarked() throws Exception {
        long id = repo.addLesson(1, 1, LocalDate.now()).id();
        assertEquals(Map.of(), repo.findMarks(id));
        var initial = Map.of(1L, AttendanceRepository.Mark.PRESENT, 2L, AttendanceRepository.Mark.ABSENT);
        repo.saveMarks(1, 1, id, Map.of(), initial);
        assertEquals(initial, repo.findMarks(id));
        var updated = Map.of(1L, AttendanceRepository.Mark.SICK);
        repo.saveMarks(1, 1, id, initial, updated);
        assertEquals(updated, repo.findMarks(id));
        assertEquals(AttendanceRepository.Mark.UNMARKED, AttendanceRepository.Mark.fromCode(null));
        assertThrows(IllegalArgumentException.class, () -> repo.saveMarks(1, 1, id, updated,
                Map.of(1L, AttendanceRepository.Mark.UNMARKED)));
    }

    @Test void cannotMarkStudentFromOtherGroupOrChangeStaleDraft() throws Exception {
        long id = repo.addLesson(1, 1, LocalDate.now()).id();
        assertThrows(SQLException.class, () -> repo.saveMarks(1, 1, id,
                Map.of(), Map.of(3L, AttendanceRepository.Mark.PRESENT)));
        assertTrue(repo.findMarks(id).isEmpty());
        var old = Map.of(1L, AttendanceRepository.Mark.PRESENT);
        repo.saveMarks(1, 1, id, Map.of(), old);
        assertThrows(SQLException.class, () -> repo.saveMarks(1, 1, id,
                Map.of(), Map.of(1L, AttendanceRepository.Mark.ABSENT)));
        assertEquals(old, repo.findMarks(id));
        assertThrows(SQLException.class, () -> repo.saveMarks(2, 1, id, old, Map.of()));
    }

    @Test void archivedMarksRemainWhenEditingActiveStudents() throws Exception {
        long id = repo.addLesson(1, 1, LocalDate.now()).id();
        var before = Map.of(1L, AttendanceRepository.Mark.PRESENT);
        repo.saveMarks(1, 1, id, Map.of(), before);
        try (Connection connection = database.open(); Statement sql = connection.createStatement()) {
            sql.executeUpdate("UPDATE students SET active = 0 WHERE id = 1");
        }
        var after = Map.of(1L, AttendanceRepository.Mark.PRESENT,
                2L, AttendanceRepository.Mark.EXCUSED);
        repo.saveMarks(1, 1, id, before, after);
        assertEquals(after, repo.findMarks(id));
        assertThrows(SQLException.class, () -> repo.saveMarks(1, 1, id, after,
                Map.of(1L, AttendanceRepository.Mark.ABSENT, 2L, AttendanceRepository.Mark.EXCUSED)));
        assertEquals(after, repo.findMarks(id));
    }

    /** Обновление приложения возвращает студента в список, сохраняя обе части истории. */
    @Test void initializationRestoresFormerlyArchivedStudentsWithoutLosingHistory() throws Exception {
        long lessonId = repo.addLesson(1, 1, LocalDate.now()).id();
        var marks = Map.of(1L, AttendanceRepository.Mark.PRESENT);
        repo.saveMarks(1, 1, lessonId, Map.of(), marks);
        var practical = new PracticalRepository(database);
        practical.saveWorks(1, 1, java.util.List.of(), java.util.List.of(
                new PracticalRepository.WorkDraft(null, "Практическая работа")));
        long workId = practical.findWorks(1, 1).getFirst().id();
        var defenses = Map.of(1L, LocalDate.now());
        practical.saveDefenses(1, 1, workId, Map.of(), defenses);
        var students = new StudentRepository(database);
        try (Connection connection = database.open(); Statement sql = connection.createStatement()) {
            sql.executeUpdate("UPDATE students SET active = 0 WHERE id = 1");
        }
        assertEquals(1, students.findStudents(1, false).size());

        database.initialize();
        database.initialize();

        assertEquals(2, students.findStudents(1, false).size());
        assertTrue(students.findStudents(1, false).stream().anyMatch(student -> student.id() == 1));
        assertEquals(marks, repo.findMarks(lessonId));
        assertEquals(defenses, practical.findDefenses(workId));
    }

    @Test void deleteLessonMakesBackupAndPreservesOtherLessons() throws Exception {
        long one = repo.addLesson(1, 1, LocalDate.now().minusDays(1)).id();
        long two = repo.addLesson(1, 1, LocalDate.now()).id();
        repo.saveMarks(1, 1, one, Map.of(), Map.of(1L, AttendanceRepository.Mark.PRESENT));
        repo.saveMarks(1, 1, two, Map.of(), Map.of(2L, AttendanceRepository.Mark.SICK));
        String backup = repo.deleteLesson(1, 1, one);
        assertTrue(Files.exists(Path.of(backup)));
        assertEquals(1, repo.findLessons(1, 1).size());
        assertEquals(Map.of(2L, AttendanceRepository.Mark.SICK), repo.findMarks(two));
        assertThrows(SQLException.class, () -> repo.deleteLesson(1, 1, one));
    }

    @Test void cannotCreateFutureLessonOrUnassignedLesson() {
        assertThrows(IllegalArgumentException.class,
                () -> repo.addLesson(1, 1, LocalDate.now().plusDays(1)));
        assertThrows(SQLException.class,
                () -> repo.addLesson(2, 2, LocalDate.now()));
    }
    @Test void lessonTypesAndSelectionCanChangeWithoutLosingMarks() throws Exception {
        var lecture = repo.addLesson(1, 1, LocalDate.now().minusDays(2),
                AttendanceRepository.LessonType.LECTURE);
        var practice = repo.addLesson(1, 1, LocalDate.now().minusDays(1),
                AttendanceRepository.LessonType.PRACTICE);
        repo.saveMarks(1, 1, practice.id(), Map.of(), Map.of(1L, AttendanceRepository.Mark.ABSENT));
        var before = repo.findLessons(1, 1);
        assertEquals(2, before.size());
        assertTrue(before.stream().allMatch(AttendanceRepository.Lesson::counted));
        repo.saveLessonPolicies(1, 1, before, before.stream().map(lesson ->
                new AttendanceRepository.LessonPolicy(lesson.id(), lesson.type(),
                        lesson.id() == lecture.id())).toList());
        var after = repo.findLessons(1, 1);
        assertEquals(1, after.stream().filter(AttendanceRepository.Lesson::counted).count());
        assertEquals(AttendanceRepository.LessonType.PRACTICE, after.getFirst().type());
        assertEquals(Map.of(1L, AttendanceRepository.Mark.ABSENT), repo.findMarks(practice.id()));
        assertThrows(SQLException.class, () -> repo.saveLessonPolicies(1, 1, before,
                before.stream().map(lesson -> new AttendanceRepository.LessonPolicy(
                        lesson.id(), lesson.type(), true)).toList()));
        assertEquals(AttendanceRepository.Mark.ABSENT,
                repo.findMarksForLessons(1, 1).get(practice.id()).get(1L));
    }

}

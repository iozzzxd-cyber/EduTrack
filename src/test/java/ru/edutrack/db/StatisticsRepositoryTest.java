package ru.edutrack.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.edutrack.model.Student;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет реальные агрегаты по дисциплине и сохранность архивной истории. */
class StatisticsRepositoryTest {
    @TempDir Path directory;
    private Database database;
    private StatisticsRepository statistics;
    private StudentRepository students;
    private AttendanceRepository attendance;
    private PracticalRepository practicals;

    @BeforeEach
    void prepare() throws Exception {
        database = new Database(directory.resolve("statistics.db"));
        database.initialize();
        try (Connection connection = database.open(); Statement sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO study_groups(name) VALUES ('ИБ-2515'), ('ИБ-2513')");
            sql.executeUpdate("INSERT INTO disciplines(name) VALUES ('Линукс'), ('РЗСП')");
            sql.executeUpdate("INSERT INTO group_disciplines(group_id, discipline_id) VALUES (1, 1), (1, 2), (2, 1)");
            sql.executeUpdate("INSERT INTO students(group_id, full_name, active) VALUES " +
                    "(1, 'Иванов Иван', 1), (1, 'Петрова Анна', 1), " +
                    "(1, 'Архивов Павел', 0), (2, 'Сидоров Семён', 1)");
        }
        statistics = new StatisticsRepository(database);
        students = new StudentRepository(database);
        attendance = new AttendanceRepository(database);
        practicals = new PracticalRepository(database);
    }

    private StatisticsRepository.Snapshot load(long groupId, long disciplineId) throws SQLException {
        return statistics.load(groupId, disciplineId, students.findStudents(groupId, true));
    }

    @Test
    void noLessonsOrWorksMeansNoPercentRatherThanZero() throws Exception {
        var result = load(1, 1);
        assertEquals(2, result.group().students());
        assertEquals("Нет данных", result.group().attendancePercent());
        assertEquals("Нет данных", result.group().defensePercent());
        assertEquals(0, result.group().unmarked());
        assertEquals("Нет данных", result.forStudent(1L).attendancePercent());
    }

    @Test
    void unmarkedExcludedFromAttendanceDenominatorAndReasonsAreSeparate() throws Exception {
        long lesson1 = attendance.addLesson(1, 1, LocalDate.now().minusDays(3)).id();
        long lesson2 = attendance.addLesson(1, 1, LocalDate.now().minusDays(2)).id();
        long lesson3 = attendance.addLesson(1, 1, LocalDate.now().minusDays(1)).id();
        attendance.saveMarks(1, 1, lesson1, Map.of(), Map.of(
                1L, AttendanceRepository.Mark.PRESENT, 2L, AttendanceRepository.Mark.EXCUSED));
        attendance.saveMarks(1, 1, lesson2, Map.of(), Map.of(
                1L, AttendanceRepository.Mark.SICK));
        var result = load(1, 1);
        assertEquals(3, result.group().lessons());
        assertEquals(3, result.group().marked());
        assertEquals(3, result.group().unmarked()); // 2 students × 3 lessons - 3 marks
        assertEquals("33%", result.group().attendancePercent());
        assertEquals(1, result.group().sick());
        assertEquals(1, result.group().excused());
        assertEquals("50%", result.forStudent(1L).attendancePercent());
        assertEquals(1, result.forStudent(1L).unmarked());
        assertEquals("0%", result.forStudent(2L).attendancePercent());
        assertEquals(2, result.forStudent(2L).unmarked());
        assertEquals(3, statistics.lessonHistory(1, 1, 1).size());
        assertEquals(AttendanceRepository.Mark.UNMARKED,
                statistics.lessonHistory(1, 1, 1).getFirst().mark());
        assertNotEquals(0L, lesson3);
    }

    @Test
    void defensePercentIsByPlannedWorksAndActiveStudentCount() throws Exception {
        var works = practicals.findWorks(1, 1);
        assertTrue(works.isEmpty());
        practicals.saveWorks(1, 1, List.of(), List.of(
                new PracticalRepository.WorkDraft(null, "ЛР1"),
                new PracticalRepository.WorkDraft(null, "ЛР2")));
        works = practicals.findWorks(1, 1);
        long workId = works.getFirst().id();
        practicals.saveDefenses(1, 1, workId, Map.of(), Map.of(1L, LocalDate.now()));
        var result = load(1, 1);
        assertEquals(2, result.group().works());
        assertEquals(4, result.group().possibleDefenses());
        assertEquals(1, result.group().defended());
        assertEquals("25%", result.group().defensePercent());
        assertEquals("50%", result.forStudent(1L).defensePercent());
        assertNull(statistics.workHistory(1, 1, 1).get(1).defendedOn());
        assertEquals(LocalDate.now(), statistics.workHistory(1, 1, 1).getFirst().defendedOn());
    }

    @Test
    void archivedResultsRemainedButNotCountedInGroup() throws Exception {
        long lesson = attendance.addLesson(1, 1, LocalDate.now()).id();
        // temporarily activate archived student to enter valid attendance mark
        try (Connection connection = database.open(); Statement sql = connection.createStatement()) {
            sql.executeUpdate("UPDATE students SET active = 1 WHERE id = 3");
        }
        attendance.saveMarks(1, 1, lesson, Map.of(), Map.of(3L, AttendanceRepository.Mark.PRESENT));
        try (Connection connection = database.open(); Statement sql = connection.createStatement()) {
            sql.executeUpdate("UPDATE students SET active = 0 WHERE id = 3");
        }
        var result = load(1, 1);
        assertEquals(2, result.group().students());
        assertEquals(0, result.group().marked());
        assertEquals("Нет данных", result.group().attendancePercent());
        assertEquals(1, result.forStudent(3L).present());
        assertEquals("100%", result.forStudent(3L).attendancePercent());
    }

    @Test
    void disciplinesAndGroupsAreCompletelyIsolated() throws Exception {
        long lesson = attendance.addLesson(1, 1, LocalDate.now()).id();
        attendance.saveMarks(1, 1, lesson, Map.of(), Map.of(1L, AttendanceRepository.Mark.PRESENT));
        assertEquals("100%", load(1, 1).group().attendancePercent());
        assertEquals("Нет данных", load(1, 2).group().attendancePercent());
        assertEquals("Нет данных", load(2, 1).group().attendancePercent());
        assertThrows(SQLException.class, () -> load(2, 2));
        assertThrows(SQLException.class, () -> statistics.lessonHistory(1, 1, 4));
        assertThrows(IllegalArgumentException.class, () ->
                statistics.load(1, 1, students.findStudents(2, true)));
    }

    @Test
    void roundingAndZeroDenominatorAreExplicit() {
        assertEquals("Нет данных", StatisticsRepository.percentage(0, 0));
        assertEquals("0%", StatisticsRepository.percentage(0, 3));
        assertEquals("67%", StatisticsRepository.percentage(2, 3));
        assertEquals("100%", StatisticsRepository.percentage(3, 3));
    }
    @Test void onlyCountedLessonsAffectAttendancePercentButAllRemainInJournal() throws Exception {
        var lecture = attendance.addLesson(1, 1, LocalDate.now().minusDays(2),
                AttendanceRepository.LessonType.LECTURE);
        var practice = attendance.addLesson(1, 1, LocalDate.now().minusDays(1),
                AttendanceRepository.LessonType.PRACTICE);
        attendance.saveMarks(1, 1, lecture.id(), Map.of(),
                Map.of(1L, AttendanceRepository.Mark.PRESENT));
        attendance.saveMarks(1, 1, practice.id(), Map.of(),
                Map.of(1L, AttendanceRepository.Mark.ABSENT));
        assertEquals("50%", load(1, 1).group().attendancePercent());
        var lessons = attendance.findLessons(1, 1);
        attendance.saveLessonPolicies(1, 1, lessons, lessons.stream()
                .map(lesson -> new AttendanceRepository.LessonPolicy(lesson.id(), lesson.type(),
                        lesson.id() == lecture.id())).toList());
        var result = load(1, 1);
        assertEquals(2, result.group().lessons());
        assertEquals(1, result.group().countedLessons());
        assertEquals(2, result.group().possibleMarks());
        assertEquals(1, result.group().unmarked());
        assertEquals("100%", result.group().attendancePercent());
        assertEquals(2, statistics.lessonHistory(1, 1, 1).size());
        assertEquals(AttendanceRepository.Mark.ABSENT, attendance.findMarks(practice.id()).get(1L));
    }

}

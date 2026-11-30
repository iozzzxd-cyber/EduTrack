package ru.edutrack.db;

import ru.edutrack.db.AttendanceRepository.Mark;
import ru.edutrack.model.Student;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Только чтение статистики посещаемости и защит для конкретной пары группа–дисциплина. */
public final class StatisticsRepository {
    private final Database database;

    /**
     * Создаёт хранилище расчётов статистики успеваемости.
     * @param database объект доступа к базе SQLite
     */
    public StatisticsRepository(Database database) {
        this.database = Objects.requireNonNull(database);
    }

    /**
     * Вычисляет округлённый процент по числителю и знаменателю; при нулевом знаменателе возвращает «Нет данных».
     * @param numerator число выполненных или присутствующих элементов
     * @param denominator общее число учитываемых элементов
     * @return строка с рассчитанным значением
     */
    public static String percentage(int numerator, int denominator) {
        if (denominator == 0) return "Нет данных";
        return Math.round(numerator * 100.0 / denominator) + "%";
    }

    /**
     * Показатели успеваемости одного студента.
     * @param lessons общее число занятий
     * @param present число присутствий
     * @param absent число пропусков без причины
     * @param excused число пропусков по уважительной причине
     * @param sick число пропусков по болезни
     * @param works число назначенных работ
     * @param defended число защит
     * @param countedLessons число учитываемых занятий
     */
    public record StudentProgress(int lessons, int present, int absent, int excused, int sick,
                                  int works, int defended, int countedLessons) {
        /**
         * Подсчитывает выставленные отметки посещаемости всех учитываемых типов.
         * @return число выставленных отметок
         */
        public int marked() { return present + absent + excused + sick; }
        /**
         * Подсчитывает незаполненные отметки учитываемых занятий.
         * @return число невыставленных отметок
         */
        public int unmarked() { return Math.max(0, countedLessons - marked()); }
        /**
         * Вычисляет процент присутствий среди выставленных отметок учитываемых занятий.
         * @return форматированный процент присутствий
         */
        public String attendancePercent() { return percentage(present, marked()); }
        /**
         * Вычисляет процент защищённых работ от числа назначенных.
         * @return форматированный процент защит
         */
        public String defensePercent() { return percentage(defended, works); }
    }

    /**
     * Сводные показатели группы по дисциплине.
     * @param students число студентов группы
     * @param lessons общее число занятий
     * @param present число присутствий
     * @param absent число пропусков без причины
     * @param excused число пропусков по уважительной причине
     * @param sick число пропусков по болезни
     * @param works число назначенных работ
     * @param defended число защит
     * @param countedLessons число учитываемых занятий
     */
    public record GroupProgress(int students, int lessons, int present, int absent,
                                int excused, int sick, int works, int defended, int countedLessons) {
        /**
         * Подсчитывает выставленные отметки посещаемости всех учитываемых типов.
         * @return число выставленных отметок
         */
        public int marked() { return present + absent + excused + sick; }
        /**
         * Вычисляет число возможных отметок для студентов группы по учитываемым занятиям.
         * @return число возможных отметок
         */
        public int possibleMarks() { return students * countedLessons; }
        /**
         * Подсчитывает незаполненные отметки учитываемых занятий.
         * @return число невыставленных отметок
         */
        public int unmarked() { return Math.max(0, possibleMarks() - marked()); }
        /**
         * Вычисляет число возможных защит по всем студентам и назначенным работам.
         * @return число возможных защит
         */
        public int possibleDefenses() { return students * works; }
        /**
         * Вычисляет процент присутствий среди выставленных отметок учитываемых занятий.
         * @return форматированный процент присутствий
         */
        public String attendancePercent() { return percentage(present, marked()); }
        /**
         * Вычисляет процент защищённых работ от числа назначенных.
         * @return форматированный процент защит
         */
        public String defensePercent() { return percentage(defended, possibleDefenses()); }
    }

    /**
     * Снимок статистики группы и отдельных студентов.
     * @param group сводные показатели группы
     * @param students карта показателей студентов по идентификаторам
     */
    public record Snapshot(GroupProgress group, Map<Long, StudentProgress> students) {
        /**
         * Формирует неизменяемый снимок статистики, копируя карту результатов студентов.
         * @param group агрегированные показатели группы
         * @param students результаты студентов по идентификаторам
         */
        public Snapshot {
            students = Map.copyOf(students);
        }
        /**
         * Находит статистику студента по идентификатору в загруженном снимке.
         * @param studentId идентификатор студента
         * @return статистика студента или null, если запись отсутствует
         */
        public StudentProgress forStudent(long studentId) {
            return students.get(studentId);
        }
    }

    /**
     * Отметка студента за конкретное занятие.
     * @param date дата занятия
     * @param mark отметка посещаемости
     */
    public record LessonResult(LocalDate date, Mark mark) {}
    /**
     * Результат защиты назначенной работы.
     * @param number порядковый номер работы
     * @param title название работы
     * @param defendedOn дата защиты или null, если работа не защищена
     */
    public record WorkResult(int number, String title, LocalDate defendedOn) {}

    private static final class Counters {
        int present;
        int absent;
        int excused;
        int sick;
        int defended;
        /**
         * Увеличивает соответствующий счётчик посещаемости по коду отметки.
         * @param code сохранённый код отметки
         * @param amount число отметок для прибавления
         */
        void increment(String code, int amount) {
            switch (code) {
                case "P" -> present += amount;
                case "A" -> absent += amount;
                case "E" -> excused += amount;
                case "S" -> sick += amount;
                default -> throw new IllegalArgumentException("Неизвестная отметка: " + code);
            }
        }
    }

    /**
     * Загружает статистику по группе и дисциплине агрегирующими SQL-запросами.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param groupStudents студенты группы
     * @return снимок статистики группы и студентов
     * @throws SQLException при ошибке SQLite
     */
    public Snapshot load(long groupId, long disciplineId, List<Student> groupStudents) throws SQLException {
        Objects.requireNonNull(groupStudents, "groupStudents");
        for (Student student : groupStudents) {
            if (student.groupId() != groupId) {
                throw new IllegalArgumentException("В списке есть студент другой группы.");
            }
        }
        try (Connection connection = database.open()) {
            long linkId = requireLink(connection, groupId, disciplineId);
            int lessons = count(connection,
                    "SELECT COUNT(*) FROM attendance_lessons WHERE group_discipline_id = ?", linkId);
            int works = count(connection,
                    "SELECT COUNT(*) FROM practical_works WHERE group_discipline_id = ?", linkId);
            int countedLessons = count(connection,
                    "SELECT COUNT(*) FROM attendance_lessons WHERE group_discipline_id = ? AND counted_for_attendance = 1", linkId);

            Map<Long, Counters> counters = new HashMap<>();
            loadAttendanceCounters(connection, linkId, groupId, counters);
            loadDefenseCounters(connection, linkId, groupId, counters);
            return summarize(groupStudents, lessons, works, countedLessons, counters);
        }
    }

    /**
     * Загружает количество отметок каждого типа по студентам.
     * @param connection соединение с базой
     * @param linkId связь группы и дисциплины
     * @param groupId идентификатор группы
     * @param counters счётчики студентов
     * @throws SQLException при ошибке SQL-запроса
     */
    private void loadAttendanceCounters(Connection connection, long linkId, long groupId,
                                        Map<Long, Counters> counters) throws SQLException {
        try (PreparedStatement sql = connection.prepareStatement("""
                SELECT m.student_id, m.mark_code, COUNT(*) AS quantity
                FROM attendance_marks m
                JOIN attendance_lessons l ON l.id = m.lesson_id
                JOIN students s ON s.id = m.student_id
                WHERE l.group_discipline_id = ? AND s.group_id = ?
                  AND l.counted_for_attendance = 1
                GROUP BY m.student_id, m.mark_code
                """)) {
            sql.setLong(1, linkId);
            sql.setLong(2, groupId);
            try (ResultSet rows = sql.executeQuery()) {
                while (rows.next()) {
                    counters.computeIfAbsent(rows.getLong("student_id"), ignored -> new Counters())
                            .increment(rows.getString("mark_code"), rows.getInt("quantity"));
                }
            }
        }
    }

    /**
     * Загружает количество защит по студентам.
     * @param connection соединение с базой
     * @param linkId связь группы и дисциплины
     * @param groupId идентификатор группы
     * @param counters счётчики студентов
     * @throws SQLException при ошибке SQL-запроса
     */
    private void loadDefenseCounters(Connection connection, long linkId, long groupId,
                                     Map<Long, Counters> counters) throws SQLException {
        try (PreparedStatement sql = connection.prepareStatement("""
                SELECT d.student_id, COUNT(*) AS quantity
                FROM practical_work_defenses d
                JOIN practical_works w ON w.id = d.work_id
                JOIN students s ON s.id = d.student_id
                WHERE w.group_discipline_id = ? AND s.group_id = ?
                GROUP BY d.student_id
                """)) {
            sql.setLong(1, linkId);
            sql.setLong(2, groupId);
            try (ResultSet rows = sql.executeQuery()) {
                while (rows.next()) {
                    counters.computeIfAbsent(rows.getLong("student_id"), ignored -> new Counters())
                            .defended = rows.getInt("quantity");
                }
            }
        }
    }

    /**
     * Формирует индивидуальные и групповые показатели из счётчиков.
     * @param groupStudents студенты группы
     * @param lessons количество занятий
     * @param works количество работ
     * @param countedLessons количество учитываемых занятий
     * @param counters счётчики по студентам
     * @return статистика группы и студентов
     */
    private Snapshot summarize(List<Student> groupStudents, int lessons, int works,
                               int countedLessons, Map<Long, Counters> counters) {
        int active = 0;
        int present = 0, absent = 0, excused = 0, sick = 0, defended = 0;
        Map<Long, StudentProgress> byStudent = new HashMap<>();
        for (Student student : groupStudents) {
            Counters c = counters.getOrDefault(student.id(), new Counters());
            byStudent.put(student.id(), new StudentProgress(lessons, c.present, c.absent,
                    c.excused, c.sick, works, c.defended, countedLessons));
            if (student.active()) {
                active++;
                present += c.present;
                absent += c.absent;
                excused += c.excused;
                sick += c.sick;
                defended += c.defended;
            }
        }
        return new Snapshot(new GroupProgress(active, lessons, present, absent,
                excused, sick, works, defended, countedLessons), byStudent);
    }

    /**
     * Хронология занятий для карточки студента, включая отсутствие отметок.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param studentId идентификатор студента
     * @return список результатов посещаемости
     * @throws SQLException при ошибке SQLite
     */
    public List<LessonResult> lessonHistory(long groupId, long disciplineId, long studentId) throws SQLException {
        try (Connection connection = database.open()) {
            checkStudent(connection, groupId, studentId);
            long linkId = requireLink(connection, groupId, disciplineId);
            try (PreparedStatement sql = connection.prepareStatement("""
                    SELECT l.lesson_date, m.mark_code
                    FROM attendance_lessons l
                    LEFT JOIN attendance_marks m ON m.lesson_id = l.id AND m.student_id = ?
                    WHERE l.group_discipline_id = ?
                    ORDER BY l.lesson_date DESC, l.id DESC
                    """)) {
                sql.setLong(1, studentId);
                sql.setLong(2, linkId);
                List<LessonResult> result = new ArrayList<>();
                try (ResultSet rows = sql.executeQuery()) {
                    while (rows.next()) {
                        result.add(new LessonResult(LocalDate.parse(rows.getString("lesson_date")),
                                Mark.fromCode(rows.getString("mark_code"))));
                    }
                }
                return result;
            }
        }
    }

    /**
     * Перечень практических работ и дат защит для карточки студента.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param studentId идентификатор студента
     * @return список результатов защит
     * @throws SQLException при ошибке SQLite
     */
    public List<WorkResult> workHistory(long groupId, long disciplineId, long studentId) throws SQLException {
        try (Connection connection = database.open()) {
            checkStudent(connection, groupId, studentId);
            long linkId = requireLink(connection, groupId, disciplineId);
            try (PreparedStatement sql = connection.prepareStatement("""
                    SELECT w.work_number, w.title, d.defended_on
                    FROM practical_works w
                    LEFT JOIN practical_work_defenses d ON d.work_id = w.id AND d.student_id = ?
                    WHERE w.group_discipline_id = ?
                    ORDER BY w.work_number ASC
                    """)) {
                sql.setLong(1, studentId);
                sql.setLong(2, linkId);
                List<WorkResult> result = new ArrayList<>();
                try (ResultSet rows = sql.executeQuery()) {
                    while (rows.next()) {
                        String defended = rows.getString("defended_on");
                        result.add(new WorkResult(rows.getInt("work_number"), rows.getString("title"),
                                defended == null ? null : LocalDate.parse(defended)));
                    }
                }
                return result;
            }
        }
    }

    /**
     * Проверяет назначение дисциплины группе и возвращает идентификатор связи.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @return идентификатор назначения дисциплины группе
     * @throws SQLException при ошибке SQLite
     */
    private long requireLink(Connection connection, long groupId, long disciplineId) throws SQLException {
        try (PreparedStatement sql = connection.prepareStatement(
                "SELECT id FROM group_disciplines WHERE group_id = ? AND discipline_id = ?")) {
            sql.setLong(1, groupId);
            sql.setLong(2, disciplineId);
            try (ResultSet rows = sql.executeQuery()) {
                if (rows.next()) return rows.getLong(1);
            }
        }
        throw new SQLException("Дисциплина не назначена выбранной группе.");
    }

    /**
     * Проверяет принадлежность студента указанной группе.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param studentId идентификатор студента
     * @throws SQLException при ошибке SQLite
     */
    private void checkStudent(Connection connection, long groupId, long studentId) throws SQLException {
        try (PreparedStatement sql = connection.prepareStatement(
                "SELECT 1 FROM students WHERE id = ? AND group_id = ?")) {
            sql.setLong(1, studentId);
            sql.setLong(2, groupId);
            try (ResultSet rows = sql.executeQuery()) {
                if (rows.next()) return;
            }
        }
        throw new SQLException("Студент не принадлежит выбранной группе.");
    }

    /**
     * Выполняет агрегирующий запрос для назначения дисциплины и читает числовой результат.
     * @param connection открытое соединение SQLite
     * @param query SQL-запрос
     * @param linkId идентификатор назначения дисциплины группе
     * @return числовой результат запроса
     * @throws SQLException при ошибке SQLite
     */
    private int count(Connection connection, String query, long linkId) throws SQLException {
        try (PreparedStatement sql = connection.prepareStatement(query)) {
            sql.setLong(1, linkId);
            try (ResultSet rows = sql.executeQuery()) {
                return rows.next() ? rows.getInt(1) : 0;
            }
        }
    }
}

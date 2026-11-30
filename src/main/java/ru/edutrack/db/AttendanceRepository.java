package ru.edutrack.db;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Хранит даты занятий и отметки посещаемости выбранной группы по дисциплине. */
public final class AttendanceRepository {
    private static final Logger LOGGER = LogManager.getLogger(AttendanceRepository.class);
    private final Database database;

    /**
     * Создаёт хранилище занятий и отметок посещаемости.
     * @param database объект доступа к базе SQLite
     */
    public AttendanceRepository(Database database) {
        this.database = Objects.requireNonNull(database);
    }

    /** Пустая отметка не создаёт записи в SQL; остальные значения сохраняются кодами. */
    public enum Mark {
        UNMARKED("", "Не отмечено", null),
        PRESENT("+", "Присутствовал", "P"),
        ABSENT("-", "Отсутствовал без причины", "A"),
        EXCUSED("у", "Уважительная причина", "E"),
        SICK("Б", "По болезни", "S");

        private final String symbol;
        private final String description;
        private final String code;

        /**
         * Связывает обозначение отметки, пояснение и код для хранения.
         * @param symbol отображаемый символ отметки
         * @param description поясняющий текст
         * @param code сохранённый код отметки
         */
        Mark(String symbol, String description, String code) {
            this.symbol = symbol;
            this.description = description;
            this.code = code;
        }

        /**
         * Возвращает отображаемое обозначение отметки.
         * @return символ отметки
         */
        public String symbol() { return symbol; }
        /**
         * Возвращает пояснение к отметке.
         * @return пояснение к отметке
         */
        public String description() { return description; }
        /**
         * Возвращает код отметки, используемый в SQLite.
         * @return код для хранения
         */
        public String code() { return code; }

        /**
         * Возвращает обозначение отметки для интерфейса.
         * @return строковое представление объекта для интерфейса
         */
        @Override public String toString() { return symbol + " — " + description; }

        /**
         * Преобразует сохранённый код в типобезопасное перечисление.
         * @param code сохранённый код отметки
         * @return отметка, соответствующая коду
         */
        public static Mark fromCode(String code) {
            for (Mark mark : values()) {
                if (Objects.equals(mark.code, code)) return mark;
            }
            throw new IllegalArgumentException("Неизвестный код посещаемости: " + code);
        }
    }

    /** Тип занятия задаётся отдельно от участия в статистике. */
    public enum LessonType {
        LECTURE("Лекция"), PRACTICE("Практическое занятие"), OTHER("Тип не указан");
        private final String label;
        /**
         * Связывает тип занятия с отображаемым названием.
         * @param label отображаемая подпись
         */
        LessonType(String label) { this.label = label; }
        /**
         * Возвращает отображаемое название типа занятия.
         * @return строковое представление объекта для интерфейса
         */
        @Override public String toString() { return label; }
    }

    /**
     * Занятие выбранной группы по дисциплине.
     * @param id идентификатор записи
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param date дата занятия
     * @param type тип занятия
     * @param counted учитывается ли занятие в статистике
     */
    public record Lesson(long id, long groupId, long disciplineId, LocalDate date,
                         LessonType type, boolean counted) {
        private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
        /**
         * Создаёт запись занятия с настройками по умолчанию.
         * @param id идентификатор записи
         * @param groupId идентификатор учебной группы
         * @param disciplineId идентификатор дисциплины
         * @param date дата занятия
         */
        public Lesson(long id, long groupId, long disciplineId, LocalDate date) {
            this(id, groupId, disciplineId, date, LessonType.OTHER, true);
        }
        /**
         * Возвращает строковое представление занятия.
         * @return строковое представление объекта для интерфейса
         */
        @Override public String toString() { return date.format(FORMAT) + " · " + type; }
    }

    /**
     * Настройки занятия для расчёта посещаемости.
     * @param id идентификатор записи
     * @param type тип занятия
     * @param counted учитывается ли занятие в статистике
     */
    public record LessonPolicy(long id, LessonType type, boolean counted) {
        /**
         * Создаёт запись настроек типа занятия и участия в статистике.
         * @param id идентификатор записи
         * @param type тип занятия
         * @param counted признак участия занятия в статистике
         */
        public LessonPolicy { Objects.requireNonNull(type, "type"); }
    }

    /**
     * Возвращает все занятия от новых к старым, включая исключённые из статистики.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @return список занятий выбранной пары группы и дисциплины
     * @throws SQLException при ошибке SQLite
     */
    public List<Lesson> findLessons(long groupId, long disciplineId) throws SQLException {
        try (Connection connection = database.open()) {
            return findLessons(connection, groupId, disciplineId);
        }
    }

    /**
     * Читает занятия выбранной группы и дисциплины через переданное соединение.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @return список занятий выбранной пары группы и дисциплины
     * @throws SQLException при ошибке SQLite
     */
    private List<Lesson> findLessons(Connection connection, long groupId, long disciplineId)
            throws SQLException {
        List<Lesson> result = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT a.id, a.lesson_date, a.lesson_type, a.counted_for_attendance
                FROM attendance_lessons a
                JOIN group_disciplines gd ON gd.id = a.group_discipline_id
                WHERE gd.group_id = ? AND gd.discipline_id = ?
                ORDER BY a.lesson_date DESC, a.id DESC
                """)) {
            statement.setLong(1, groupId);
            statement.setLong(2, disciplineId);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.add(new Lesson(rs.getLong("id"), groupId, disciplineId,
                            LocalDate.parse(rs.getString("lesson_date")),
                            LessonType.valueOf(rs.getString("lesson_type")),
                            rs.getInt("counted_for_attendance") == 1));
                }
            }
        }
        return result;
    }

    /**
     * Для старых вызовов по умолчанию ставится тип OTHER и участие в статистике.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param date дата занятия
     * @return созданное занятие
     * @throws SQLException при ошибке SQLite
     */
    public Lesson addLesson(long groupId, long disciplineId, LocalDate date) throws SQLException {
        return addLesson(groupId, disciplineId, date, LessonType.OTHER);
    }

    /**
     * Создаёт занятие, включённое в статистику по умолчанию.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param date дата занятия
     * @param type тип занятия
     * @return созданное занятие
     * @throws SQLException при ошибке SQLite
     */
    public Lesson addLesson(long groupId, long disciplineId, LocalDate date,
                            LessonType type) throws SQLException {
        validateDate(date);
        Objects.requireNonNull(type, "type");
        try (Connection connection = database.open()) {
            long linkId = requireLinkId(connection, groupId, disciplineId);
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO attendance_lessons(group_discipline_id, lesson_date, lesson_type)
                    VALUES (?, ?, ?)
                    """)) {
                statement.setLong(1, linkId);
                statement.setString(2, date.toString());
                statement.setString(3, type.name());
                try {
                    statement.executeUpdate();
                } catch (SQLException error) {
                    if (error.getMessage() != null && error.getMessage().contains("UNIQUE")) {
                        throw new SQLException("Занятие на эту дату уже существует для выбранной группы и дисциплины.", error);
                    }
                    throw error;
                }
            }
            try (PreparedStatement statement = connection.prepareStatement("SELECT last_insert_rowid()");
                 ResultSet id = statement.executeQuery()) {
                if (id.next()) {
                    LOGGER.info("Занятие добавлено");
                    return new Lesson(id.getLong(1), groupId, disciplineId, date, type, true);
                }
            }
            throw new SQLException("Не удалось получить идентификатор созданного занятия.");
        }
    }

    /**
     * Массовое изменение типа и участия в статистике в одной транзакции.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param original исходный сохранённый снимок
     * @param desired желаемое состояние после внесения изменений
     * @throws SQLException при ошибке SQLite
     */
    public void saveLessonPolicies(long groupId, long disciplineId, List<Lesson> original,
                                   List<LessonPolicy> desired) throws SQLException {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(desired, "desired");
        if (original.size() != desired.size()) {
            throw new IllegalArgumentException("Нельзя добавить или удалить занятия через настройку статистики.");
        }
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                requireLinkId(connection, groupId, disciplineId);
                if (!findLessons(connection, groupId, disciplineId).equals(original)) {
                    throw new SQLException("Список занятий изменился. Обновите журнал и повторите настройку.");
                }
                Map<Long, LessonPolicy> options = new HashMap<>();
                for (LessonPolicy policy : desired) {
                    if (options.put(policy.id(), policy) != null) {
                        throw new IllegalArgumentException("Повторяющийся идентификатор занятия.");
                    }
                }
                try (PreparedStatement update = connection.prepareStatement("""
                        UPDATE attendance_lessons
                        SET lesson_type = ?, counted_for_attendance = ?
                        WHERE id = ?
                        """)) {
                    for (Lesson lesson : original) {
                        LessonPolicy policy = options.remove(lesson.id());
                        if (policy == null) {
                            throw new IllegalArgumentException("Отсутствует настройка для занятия.");
                        }
                        if (lesson.type() == policy.type() && lesson.counted() == policy.counted()) continue;
                        update.setString(1, policy.type().name());
                        update.setInt(2, policy.counted() ? 1 : 0);
                        update.setLong(3, lesson.id());
                        if (update.executeUpdate() != 1) throw new SQLException("Занятие исчезло из базы.");
                    }
                    if (!options.isEmpty()) throw new IllegalArgumentException("Обнаружено чужое занятие.");
                }
                connection.commit();
                LOGGER.info("Настройки учёта занятий сохранены");
            } catch (SQLException | RuntimeException error) {
                Database.rollback(connection, error);
                throw error;
            }
        }
    }

    /**
     * Все отметки дисциплины одним запросом для общего журнала.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @return карта данных, сформированная описанной операцией
     * @throws SQLException при ошибке SQLite
     */
    public Map<Long, Map<Long, Mark>> findMarksForLessons(long groupId, long disciplineId)
            throws SQLException {
        Map<Long, Map<Long, Mark>> result = new HashMap<>();
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement("""
                 SELECT m.lesson_id, m.student_id, m.mark_code
                 FROM attendance_marks m
                 JOIN attendance_lessons l ON l.id = m.lesson_id
                 JOIN group_disciplines gd ON gd.id = l.group_discipline_id
                 JOIN students s ON s.id = m.student_id
                 WHERE gd.group_id = ? AND gd.discipline_id = ? AND s.group_id = ?
                 """)) {
            statement.setLong(1, groupId);
            statement.setLong(2, disciplineId);
            statement.setLong(3, groupId);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.computeIfAbsent(rs.getLong("lesson_id"), unused -> new HashMap<>())
                            .put(rs.getLong("student_id"), Mark.fromCode(rs.getString("mark_code")));
                }
            }
        }
        return result;
    }

    /**
     * Получает только выставленные отметки; «–» представлен отсутствием записи.
     * @param lessonId идентификатор занятия
     * @return карта отметок по идентификаторам студентов
     * @throws SQLException при ошибке SQLite
     */
    public Map<Long, Mark> findMarks(long lessonId) throws SQLException {
        try (Connection connection = database.open()) {
            return findMarks(connection, lessonId);
        }
    }

    /**
     * Читает сохранённые отметки выбранного занятия через переданное соединение.
     * @param connection открытое соединение SQLite
     * @param lessonId идентификатор занятия
     * @return карта отметок по идентификаторам студентов
     * @throws SQLException при ошибке SQLite
     */
    private Map<Long, Mark> findMarks(Connection connection, long lessonId) throws SQLException {
        Map<Long, Mark> result = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT student_id, mark_code FROM attendance_marks WHERE lesson_id = ?")) {
            statement.setLong(1, lessonId);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.put(rs.getLong("student_id"), Mark.fromCode(rs.getString("mark_code")));
                }
            }
        }
        return result;
    }

    /**
     * Сохраняет изменения отметок атомарно, проверяя принадлежность к группе и устаревший черновик.
     * Уже сохранённые отметки архивных студентов не затрагиваются.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param lessonId идентификатор занятия
     * @param original исходный сохранённый снимок
     * @param desired желаемое состояние после внесения изменений
     * @throws SQLException при ошибке SQLite
     */
    public void saveMarks(long groupId, long disciplineId, long lessonId,
                          Map<Long, Mark> original, Map<Long, Mark> desired) throws SQLException {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(desired, "desired");
        if (desired.entrySet().stream().anyMatch(entry -> entry.getKey() == null
                || entry.getValue() == null || entry.getValue() == Mark.UNMARKED)) {
            throw new IllegalArgumentException("Неотмеченные занятия не сохраняются как отдельные отметки.");
        }
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                requireLesson(connection, groupId, disciplineId, lessonId);
                if (!findMarks(connection, lessonId).equals(original)) {
                    throw new SQLException("Отметки изменились в другом окне. Перезагрузите журнал.");
                }
                // Проверяем только изменённые записи: старые отметки архивных студентов сохраняются.
                for (Long studentId : unionIds(original, desired)) {
                    if (Objects.equals(original.get(studentId), desired.get(studentId))) continue;
                    try (PreparedStatement check = connection.prepareStatement(
                            "SELECT 1 FROM students WHERE id = ? AND group_id = ? AND active = 1")) {
                        check.setLong(1, studentId);
                        check.setLong(2, groupId);
                        try (ResultSet rs = check.executeQuery()) {
                            if (!rs.next()) throw new SQLException(
                                    "Отметку можно изменить только для активного студента выбранной группы.");
                        }
                    }
                }
                try (PreparedStatement remove = connection.prepareStatement(
                        "DELETE FROM attendance_marks WHERE lesson_id = ? AND student_id = ?");
                     PreparedStatement upsert = connection.prepareStatement("""
                        INSERT INTO attendance_marks(lesson_id, student_id, mark_code) VALUES (?, ?, ?)
                        ON CONFLICT(lesson_id, student_id) DO UPDATE SET mark_code = excluded.mark_code
                        """)) {
                    for (Long studentId : unionIds(original, desired)) {
                        Mark oldValue = original.get(studentId);
                        Mark newValue = desired.get(studentId);
                        if (oldValue == newValue) continue;
                        if (newValue == null) {
                            remove.setLong(1, lessonId);
                            remove.setLong(2, studentId);
                            remove.executeUpdate();
                        } else {
                            upsert.setLong(1, lessonId);
                            upsert.setLong(2, studentId);
                            upsert.setString(3, newValue.code());
                            upsert.executeUpdate();
                        }
                    }
                }
                connection.commit();
                LOGGER.info("Отметки посещаемости сохранены");
            } catch (SQLException | RuntimeException exception) {
                Database.rollback(connection, exception);
                throw exception;
            }
        }
    }

    /**
     * Удаляет ошибочно созданное занятие после резервного копирования.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param lessonId идентификатор занятия
     * @return путь к резервной копии, созданной перед удалением
     * @throws SQLException при ошибке SQLite
     */
    public String deleteLesson(long groupId, long disciplineId, long lessonId) throws SQLException {
        try (Connection check = database.open()) {
            requireLesson(check, groupId, disciplineId, lessonId);
        }
        // Делаем копию даже для пустого занятия: удаление должно оставаться восстановимым.
        String backupPath = database.createBackup("attendance_lesson_delete").toString();
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                requireLesson(connection, groupId, disciplineId, lessonId);
                try (PreparedStatement marks = connection.prepareStatement(
                        "DELETE FROM attendance_marks WHERE lesson_id = ?");
                     PreparedStatement lesson = connection.prepareStatement(
                        "DELETE FROM attendance_lessons WHERE id = ?")) {
                    marks.setLong(1, lessonId);
                    marks.executeUpdate();
                    lesson.setLong(1, lessonId);
                    if (lesson.executeUpdate() != 1) throw new SQLException("Занятие больше не существует.");
                }
                connection.commit();
                LOGGER.info("Занятие удалено");
                return backupPath;
            } catch (SQLException | RuntimeException exception) {
                Database.rollback(connection, exception);
                throw exception;
            }
        }
    }

    /**
     * Объединяет идентификаторы студентов из двух наборов отметок.
     * @param a первый набор отметок
     * @param b второй набор отметок
     * @return множество идентификаторов из обоих наборов
     */
    private java.util.Set<Long> unionIds(Map<Long, Mark> a, Map<Long, Mark> b) {
        java.util.Set<Long> union = new java.util.HashSet<>(a.keySet());
        union.addAll(b.keySet());
        return union;
    }

    /**
     * Проверяет принадлежность занятия выбранной группе и дисциплине.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param lessonId идентификатор занятия
     * @throws SQLException при ошибке SQLite
     */
    private void requireLesson(Connection connection, long groupId, long disciplineId,
                               long lessonId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT 1 FROM attendance_lessons a
                JOIN group_disciplines gd ON gd.id = a.group_discipline_id
                WHERE a.id = ? AND gd.group_id = ? AND gd.discipline_id = ?
                """)) {
            statement.setLong(1, lessonId);
            statement.setLong(2, groupId);
            statement.setLong(3, disciplineId);
            try (ResultSet rs = statement.executeQuery()) {
                if (rs.next()) return;
            }
        }
        throw new SQLException("Занятие не найдено у выбранной группы по выбранной дисциплине.");
    }

    /**
     * Находит идентификатор назначения дисциплины группе или сообщает об отсутствии назначения.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @return идентификатор назначения дисциплины группе
     * @throws SQLException при ошибке SQLite
     */
    private long requireLinkId(Connection connection, long groupId, long disciplineId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id FROM group_disciplines WHERE group_id = ? AND discipline_id = ?")) {
            statement.setLong(1, groupId);
            statement.setLong(2, disciplineId);
            try (ResultSet rs = statement.executeQuery()) {
                if (rs.next()) return rs.getLong(1);
            }
        }
        throw new SQLException("Дисциплина не назначена выбранной группе.");
    }

    /**
     * Проверяет допустимость даты занятия.
     * @param date дата занятия
     */
    private void validateDate(LocalDate date) {
        if (date == null || date.isAfter(LocalDate.now()) || date.isBefore(LocalDate.of(2000, 1, 1))) {
            throw new IllegalArgumentException("Укажите дату занятия от 01.01.2000 до сегодняшнего дня.");
        }
    }
}

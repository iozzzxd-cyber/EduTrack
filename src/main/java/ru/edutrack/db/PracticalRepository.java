package ru.edutrack.db;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Хранит практические работы конкретной группы/дисциплины и результаты защит. */
public final class PracticalRepository {
    private static final Logger LOGGER = LogManager.getLogger(PracticalRepository.class);
    private final Database database;

    /**
     * Создаёт хранилище практических работ и дат защит.
     * @param database объект доступа к базе SQLite
     */
    public PracticalRepository(Database database) {
        this.database = Objects.requireNonNull(database);
    }

    /**
     * Назначенная практическая работа.
     * @param id идентификатор записи
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param number порядковый номер работы
     * @param title название работы
     */
    public record Work(long id, long groupId, long disciplineId, int number, String title) {
        /**
         * Возвращает номер и название практической работы.
         * @return строковое представление объекта для интерфейса
         */
        @Override public String toString() {
            return "№" + number + " — " + title;
        }
    }

    /**
     * Редактируемая запись практической работы.
     * @param id идентификатор сохранённой записи или null для новой записи
     * @param title название работы
     */
    public record WorkDraft(Long id, String title) {}

    /**
     * Читает назначенные практические работы группы по дисциплине в порядке нумерации.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @return список работ в порядке нумерации
     * @throws SQLException при ошибке SQLite
     */
    public List<Work> findWorks(long groupId, long disciplineId) throws SQLException {
        try (Connection connection = database.open()) {
            return findWorks(connection, groupId, disciplineId);
        }
    }

    /**
     * Читает назначенные практические работы группы по дисциплине в порядке нумерации.
     * @param connection открытое соединение SQLite
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @return список работ в порядке нумерации
     * @throws SQLException при ошибке SQLite
     */
    private List<Work> findWorks(Connection connection, long groupId, long disciplineId)
            throws SQLException {
        List<Work> works = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT pw.id, pw.work_number, pw.title FROM practical_works pw
                JOIN group_disciplines gd ON gd.id = pw.group_discipline_id
                WHERE gd.group_id = ? AND gd.discipline_id = ?
                ORDER BY pw.work_number, pw.id
                """)) {
            statement.setLong(1, groupId);
            statement.setLong(2, disciplineId);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    works.add(new Work(rs.getLong("id"), groupId, disciplineId,
                            rs.getInt("work_number"), rs.getString("title")));
                }
            }
        }
        return works;
    }

    /**
     * Сохраняет целиком черновик: добавления, переименования, удаления и нумерацию.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param original исходный сохранённый снимок
     * @param desired желаемое состояние после внесения изменений
     * @throws SQLException при ошибке SQLite
     */
    public void saveWorks(long groupId, long disciplineId, List<Work> original,
                          List<WorkDraft> desired) throws SQLException {
        Objects.requireNonNull(original);
        Objects.requireNonNull(desired);
        if (desired.size() > 100) throw new IllegalArgumentException("Допускается не более 100 работ.");
        Set<Long> knownIds = new HashSet<>();
        for (Work work : original) {
            if (work.groupId() != groupId || work.disciplineId() != disciplineId ||
                    !knownIds.add(work.id())) throw new IllegalArgumentException("Некорректный исходный список.");
        }
        Set<Long> retained = new HashSet<>();
        Set<String> titles = new HashSet<>();
        List<WorkDraft> normalized = new ArrayList<>();
        for (WorkDraft draft : desired) {
            String title = normalizeTitle(draft.title());
            if (!titles.add(title.toLowerCase(java.util.Locale.ROOT))) {
                throw new IllegalArgumentException("Повторяется название работы: " + title);
            }
            if (draft.id() != null && (!knownIds.contains(draft.id()) || !retained.add(draft.id()))) {
                throw new IllegalArgumentException("В списке есть неизвестная или повторная работа.");
            }
            normalized.add(new WorkDraft(draft.id(), title));
        }
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                long linkId = requireLinkId(connection, groupId, disciplineId);
                if (!findWorks(connection, groupId, disciplineId).equals(original)) {
                    throw new SQLException("Список работ изменился в другом окне. Перезагрузите настройки.");
                }
                try (PreparedStatement delete = connection.prepareStatement("DELETE FROM practical_works WHERE id = ?")) {
                    for (Work work : original) {
                        if (!retained.contains(work.id())) {
                            delete.setLong(1, work.id());
                            delete.executeUpdate(); // FK запрещает удалять работу с результатами защит.
                        }
                    }
                }
                // Переносим оставшиеся номера во временный диапазон, избегая UNIQUE-конфликтов.
                int offset = 1_000_000;
                try (PreparedStatement temp = connection.prepareStatement(
                        "UPDATE practical_works SET work_number = ? WHERE id = ?")) {
                    int index = 0;
                    for (WorkDraft work : normalized) {
                        if (work.id() != null) {
                            temp.setInt(1, offset + ++index);
                            temp.setLong(2, work.id());
                            temp.executeUpdate();
                        }
                    }
                }
                try (PreparedStatement update = connection.prepareStatement(
                        "UPDATE practical_works SET work_number = ?, title = ? WHERE id = ?");
                     PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO practical_works(group_discipline_id, work_number, title) VALUES (?, ?, ?)")) {
                    int number = 0;
                    for (WorkDraft work : normalized) {
                        number++;
                        if (work.id() != null) {
                            update.setInt(1, number);
                            update.setString(2, work.title());
                            update.setLong(3, work.id());
                            if (update.executeUpdate() != 1) throw new SQLException("Работа не найдена.");
                        } else {
                            insert.setLong(1, linkId);
                            insert.setInt(2, number);
                            insert.setString(3, work.title());
                            insert.executeUpdate();
                        }
                    }
                }
                connection.commit();
                LOGGER.info("Список практических работ сохранён");
            } catch (SQLException | RuntimeException exception) {
                Database.rollback(connection, exception);
                throw exception;
            }
        }
    }

    /**
     * Итоги копирования названий практических работ.
     * @param copied число скопированных работ
     * @param skipped число пропущенных работ
     */
    public record CopyResult(int copied, int skipped) {}

    /**
     * Копирует названия выбранных работ в другую пару группы и дисциплины, пропуская дубликаты и не перенося результаты защит.
     * @param sourceGroupId идентификатор исходной группы
     * @param sourceDisciplineId идентификатор исходной дисциплины
     * @param targetGroupId идентификатор группы назначения
     * @param targetDisciplineId идентификатор дисциплины назначения
     * @param selectedIds идентификаторы выбранных работ
     * @return итоги копирования работ
     * @throws SQLException при ошибке SQLite
     */
    public CopyResult copyWorks(long sourceGroupId, long sourceDisciplineId,
                                long targetGroupId, long targetDisciplineId,
                                List<Long> selectedIds) throws SQLException {
        Objects.requireNonNull(selectedIds, "selectedIds");
        if (sourceGroupId == targetGroupId && sourceDisciplineId == targetDisciplineId) {
            throw new IllegalArgumentException("Выберите другую группу или дисциплину.");
        }
        if (selectedIds.isEmpty() || selectedIds.size() > 100
                || new HashSet<>(selectedIds).size() != selectedIds.size()
                || selectedIds.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Выберите от 1 до 100 разных сохранённых работ.");
        }
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                requireLinkId(connection, sourceGroupId, sourceDisciplineId);
                long targetLink = requireLinkId(connection, targetGroupId, targetDisciplineId);
                List<Work> source = findWorks(connection, sourceGroupId, sourceDisciplineId);
                List<Work> target = findWorks(connection, targetGroupId, targetDisciplineId);
                Map<Long, Work> sourceById = new HashMap<>();
                for (Work work : source) sourceById.put(work.id(), work);
                Set<String> existing = new HashSet<>();
                int nextNumber = 0;
                for (Work work : target) {
                    existing.add(normalizeTitle(work.title()).toLowerCase(java.util.Locale.ROOT));
                    nextNumber = Math.max(nextNumber, work.number());
                }
                int copied = 0, skipped = 0;
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO practical_works(group_discipline_id, work_number, title) VALUES (?, ?, ?)")) {
                    for (Long id : selectedIds) {
                        Work chosen = sourceById.get(id);
                        if (chosen == null) {
                            throw new SQLException("Работа не принадлежит исходной группе и дисциплине.");
                        }
                        String title = normalizeTitle(chosen.title());
                        if (!existing.add(title.toLowerCase(java.util.Locale.ROOT))) {
                            skipped++;
                            continue;
                        }
                        insert.setLong(1, targetLink);
                        insert.setInt(2, ++nextNumber);
                        insert.setString(3, title);
                        insert.executeUpdate();
                        copied++;
                    }
                }
                if (target.size() + copied > 100) {
                    throw new IllegalArgumentException("В группе назначения не может быть больше 100 практических работ.");
                }
                connection.commit();
                LOGGER.info("Копирование практических работ завершено");
                return new CopyResult(copied, skipped);
            } catch (SQLException | RuntimeException error) {
                Database.rollback(connection, error);
                throw error;
            }
        }
    }

    /**
     * Дата успешной защиты для каждого студента; отсутствие записи означает «не защищена».
     * @param workId идентификатор практической работы
     * @return карта дат защит по идентификаторам студентов
     * @throws SQLException при ошибке SQLite
     */
    public Map<Long, LocalDate> findDefenses(long workId) throws SQLException {
        try (Connection connection = database.open()) {
            return findDefenses(connection, workId);
        }
    }

    /**
     * Читает сохранённые даты защит выбранной работы через переданное соединение.
     * @param connection открытое соединение SQLite
     * @param workId идентификатор практической работы
     * @return карта дат защит по идентификаторам студентов
     * @throws SQLException при ошибке SQLite
     */
    private Map<Long, LocalDate> findDefenses(Connection connection, long workId) throws SQLException {
        Map<Long, LocalDate> result = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT student_id, defended_on FROM practical_work_defenses WHERE work_id = ?")) {
            statement.setLong(1, workId);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.put(rs.getLong("student_id"), LocalDate.parse(rs.getString("defended_on")));
                }
            }
        }
        return result;
    }

    /**
     * Применяет изменение отметок за одну работу атомарно; результаты архивных студентов не удаляет.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param workId идентификатор практической работы
     * @param original исходный сохранённый снимок
     * @param desired желаемое состояние после внесения изменений
     * @throws SQLException при ошибке SQLite
     */
    public void saveDefenses(long groupId, long disciplineId, long workId,
                             Map<Long, LocalDate> original, Map<Long, LocalDate> desired)
            throws SQLException {
        Objects.requireNonNull(original);
        Objects.requireNonNull(desired);
        if (desired.keySet().stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Не указан идентификатор студента.");
        }
        for (LocalDate date : desired.values()) {
            if (date == null || date.isAfter(LocalDate.now()) || date.isBefore(LocalDate.of(2000, 1, 1))) {
                throw new IllegalArgumentException("Укажите допустимую дату защиты, не позже сегодняшней.");
            }
        }
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                long linkId = requireLinkId(connection, groupId, disciplineId);
                try (PreparedStatement check = connection.prepareStatement(
                        "SELECT 1 FROM practical_works WHERE id = ? AND group_discipline_id = ?")) {
                    check.setLong(1, workId);
                    check.setLong(2, linkId);
                    try (ResultSet rs = check.executeQuery()) {
                        if (!rs.next()) throw new SQLException("Практическая работа не найдена.");
                    }
                }
                if (!findDefenses(connection, workId).equals(original)) {
                    throw new SQLException("Результаты защит изменились в другом окне. Обновите журнал.");
                }
                for (Long id : desired.keySet()) {
                    try (PreparedStatement check = connection.prepareStatement(
                            "SELECT 1 FROM students WHERE id = ? AND group_id = ?")) {
                        check.setLong(1, id);
                        check.setLong(2, groupId);
                        try (ResultSet rs = check.executeQuery()) {
                            if (!rs.next()) throw new SQLException("Студент не принадлежит выбранной группе.");
                        }
                    }
                }
                try (PreparedStatement remove = connection.prepareStatement(
                        "DELETE FROM practical_work_defenses WHERE work_id = ? AND student_id = ?");
                     PreparedStatement upsert = connection.prepareStatement("""
                        INSERT INTO practical_work_defenses(work_id, student_id, defended_on)
                        VALUES (?, ?, ?)
                        ON CONFLICT(work_id, student_id) DO UPDATE SET defended_on = excluded.defended_on
                        """)) {
                    for (Long studentId : original.keySet()) {
                        if (!desired.containsKey(studentId)) {
                            remove.setLong(1, workId);
                            remove.setLong(2, studentId);
                            remove.executeUpdate();
                        }
                    }
                    for (var entry : desired.entrySet()) {
                        if (!Objects.equals(original.get(entry.getKey()), entry.getValue())) {
                            upsert.setLong(1, workId);
                            upsert.setLong(2, entry.getKey());
                            upsert.setString(3, entry.getValue().toString());
                            upsert.executeUpdate();
                        }
                    }
                }
                connection.commit();
                LOGGER.info("Результаты защит сохранены");
            } catch (SQLException | RuntimeException exception) {
                Database.rollback(connection, exception);
                throw exception;
            }
        }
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
        throw new SQLException("Эта дисциплина не назначена выбранной группе.");
    }

    /**
     * Проверяет и нормализует название практической работы.
     * @param name название работы
     * @return нормализованное название работы
     */
    public static String normalizeTitle(String name) {
        if (name == null) throw new IllegalArgumentException("Введите название практической работы.");
        String normalized = name.strip().replaceAll("\\s+", " ");
        if (normalized.isEmpty() || normalized.length() > 150) {
            throw new IllegalArgumentException("Название должно содержать от 1 до 150 символов.");
        }
        return normalized;
    }
}

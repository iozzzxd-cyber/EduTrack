package ru.edutrack.db;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import ru.edutrack.model.Discipline;
import ru.edutrack.model.StudyGroup;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** SQL-операции над группами, дисциплинами и их связями. */
public final class CatalogRepository {
    private static final Logger LOGGER = LogManager.getLogger(CatalogRepository.class);
    private final Database database;

    /**
     * Создаёт объект доступа к данным.
     * @param database инициализированная база данных
     */
    public CatalogRepository(Database database) {
        this.database = Objects.requireNonNull(database);
    }

    /**
     * Читает учебные группы из справочника.
     * @return все учебные группы по алфавиту
     * @throws SQLException при ошибке SQLite
     */
    public List<StudyGroup> findGroups() throws SQLException {
        List<StudyGroup> groups = new ArrayList<>();
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT id, name FROM study_groups ORDER BY name");
             ResultSet results = statement.executeQuery()) {
            while (results.next()) {
                groups.add(new StudyGroup(results.getLong("id"), results.getString("name")));
            }
        }
        return groups;
    }

    /**
     * Читает общий справочник дисциплин.
     * @return все дисциплины, в том числе ещё не назначенные группам
     * @throws SQLException при ошибке SQLite
     */
    public List<Discipline> findDisciplines() throws SQLException {
        List<Discipline> disciplines = new ArrayList<>();
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT id, name FROM disciplines ORDER BY name");
             ResultSet results = statement.executeQuery()) {
            while (results.next()) {
                disciplines.add(new Discipline(results.getLong("id"), results.getString("name")));
            }
        }
        return disciplines;
    }

    /**
     * Читает дисциплины, назначенные указанной группе.
     * @param groupId идентификатор группы
     * @return дисциплины, назначенные данной группе
     * @throws SQLException при ошибке SQLite
     */
    public List<Discipline> findDisciplinesForGroup(long groupId) throws SQLException {
        List<Discipline> disciplines = new ArrayList<>();
        String sql = """
                SELECT d.id, d.name FROM disciplines d
                JOIN group_disciplines gd ON gd.discipline_id = d.id
                WHERE gd.group_id = ? ORDER BY d.name
                """;
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, groupId);
            try (ResultSet results = statement.executeQuery()) {
                while (results.next()) {
                    disciplines.add(new Discipline(results.getLong("id"), results.getString("name")));
                }
            }
        }
        return disciplines;
    }

    /**
     * Читает идентификаторы дисциплин, назначенных группе.
     * @param groupId идентификатор группы
     * @return множество ID назначенных ей дисциплин
     * @throws SQLException при ошибке SQLite
     */
    public Set<Long> findAssignedDisciplineIds(long groupId) throws SQLException {
        Set<Long> assigned = new HashSet<>();
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT discipline_id FROM group_disciplines WHERE group_id = ?")) {
            statement.setLong(1, groupId);
            try (ResultSet results = statement.executeQuery()) {
                while (results.next()) {
                    assigned.add(results.getLong(1));
                }
            }
        }
        return assigned;
    }

    /**
     * Добавляет новую учебную группу.
     * @param name название новой группы
     * @throws SQLException при ошибке SQLite
     */
    public void addGroup(String name) throws SQLException {
        executeNameInsert("INSERT INTO study_groups(name) VALUES (?)", name);
        LOGGER.info("Группа добавлена");
    }

    /**
     * Добавляет новую дисциплину.
     * @param name название новой дисциплины
     * @throws SQLException при ошибке SQLite
     */
    public void addDiscipline(String name) throws SQLException {
        executeNameInsert("INSERT INTO disciplines(name) VALUES (?)", name);
        LOGGER.info("Дисциплина добавлена");
    }

    /**
     * Обновляет название учебной группы.
     * @param id идентификатор редактируемой группы
     * @param name новое название группы
     * @throws SQLException при ошибке SQLite
     */
    public void renameGroup(long id, String name) throws SQLException {
        executeRename("UPDATE study_groups SET name = ? WHERE id = ?", id, name);
        LOGGER.info("Название группы изменено");
    }

    /**
     * Обновляет название дисциплины.
     * @param id идентификатор редактируемой дисциплины
     * @param name новое название дисциплины
     * @throws SQLException при ошибке SQLite
     */
    public void renameDiscipline(long id, String name) throws SQLException {
        executeRename("UPDATE disciplines SET name = ? WHERE id = ?", id, name);
        LOGGER.info("Название дисциплины изменено");
    }

    /**
     * Удаляет группу, её студентов, занятия, работы и учебные результаты.
     * Перед удалением создаёт резервную копию; общие дисциплины сохраняются.
     * @param id идентификатор группы
     * @throws SQLException при отсутствии группы или ошибке БД
     */
    public void deleteGroup(long id) throws SQLException {
        try (Connection check = database.open()) {
            if (!exists(check, "SELECT EXISTS(SELECT 1 FROM study_groups WHERE id = ?)", id)) {
                throw new SQLException("Группа не найдена. Обновите список.");
            }
        }
        database.createBackup("group_delete");
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                deleteGroupRecords(connection, id);
                if (executeDelete(connection, "DELETE FROM study_groups WHERE id = ?", id) != 1) {
                    throw new SQLException("Группа не найдена. Обновите список.");
                }
                connection.commit();
                LOGGER.info("Группа удалена вместе с учебными данными");
            } catch (SQLException | RuntimeException failure) {
                Database.rollback(connection, failure);
                throw failure;
            }
        }
    }

    /**
     * Удаляет зависимые записи группы от дочерних таблиц к родительским.
     * @param connection соединение с открытой транзакцией
     * @param id идентификатор группы
     * @throws SQLException при ошибке SQLite
     */
    private void deleteGroupRecords(Connection connection, long id) throws SQLException {
        StudentRepository.deleteHistory(connection, id, null);
        executeDelete(connection, "DELETE FROM students WHERE group_id = ?", id);
        executeDelete(connection, """
                DELETE FROM attendance_lessons WHERE group_discipline_id IN
                    (SELECT id FROM group_disciplines WHERE group_id = ?)
                """, id);
        executeDelete(connection, """
                DELETE FROM practical_works WHERE group_discipline_id IN
                    (SELECT id FROM group_disciplines WHERE group_id = ?)
                """, id);
        executeDelete(connection, "DELETE FROM group_disciplines WHERE group_id = ?", id);
    }

    /**
     * Удаляет неиспользуемую дисциплину и её назначения группам атомарно.
     * Используемые учебными результатами дисциплины удалить нельзя.
     * @param id идентификатор дисциплины
     * @throws SQLException при ошибке БД или наличии связанных данных
     */
    public void deleteDiscipline(long id) throws SQLException {
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                if (exists(connection, """
                        SELECT EXISTS(SELECT 1 FROM practical_works pw
                        JOIN group_disciplines gd ON gd.id = pw.group_discipline_id
                        WHERE gd.discipline_id = ?)
                        """, id)) {
                    throw new SQLException("Нельзя удалить дисциплину: по ней уже созданы практические работы.");
                }
                executeDelete(connection, "DELETE FROM group_disciplines WHERE discipline_id = ?", id);
                if (executeDelete(connection, "DELETE FROM disciplines WHERE id = ?", id) != 1) {
                    throw new SQLException("Дисциплина не найдена. Обновите список.");
                }
                connection.commit();
                LOGGER.info("Дисциплина удалена");
            } catch (SQLException | RuntimeException failure) {
                Database.rollback(connection, failure);
                throw failure;
            }
        }
    }

    /**
     * Проверяет существование записи по запросу SQL.
     * @return есть ли записи, отвечающие условию SQL EXISTS
     * @param connection открытое соединение SQLite
     * @param sql SQL-запрос с параметрами
     * @param id идентификатор записи
     * @throws SQLException при ошибке SQLite
     */
    private boolean exists(Connection connection, String sql, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    /**
     * Выполняет удаление записи по идентификатору.
     * @return количество удалённых записей
     * @param connection открытое соединение SQLite
     * @param sql SQL-запрос с параметрами
     * @param id идентификатор записи
     * @throws SQLException при ошибке SQLite
     */
    private int executeDelete(Connection connection, String sql, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            return statement.executeUpdate();
        }
    }

    /**
     * Назначает дисциплину группе или снимает назначение.
     * При наличии зависимых результатов SQLite не разрешит удалить используемую связь.
     * @param groupId идентификатор группы
     * @param disciplineId идентификатор дисциплины
     * @param assigned true — назначить; false — снять назначение
     * @throws SQLException при ошибке SQLite
     */
    public void setAssignment(long groupId, long disciplineId, boolean assigned) throws SQLException {
        String sql = assigned
                ? "INSERT OR IGNORE INTO group_disciplines(group_id, discipline_id) VALUES (?, ?)"
                : "DELETE FROM group_disciplines WHERE group_id = ? AND discipline_id = ?";
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, groupId);
            statement.setLong(2, disciplineId);
            statement.executeUpdate();
        }
    }

    /**
     * Атомарно сохраняет весь набор дисциплин конкретной группы.
     * Меняет только отличающиеся связи: уже существующие записи не удаляются.
     * В случае ошибки (например, связь используется практической работой)
     * откатываются ВСЕ изменения текущего сохранения.
     * @param groupId идентификатор группы
     * @param desiredIds идентификаторы дисциплин, которые должны остаться назначенными
     * @throws SQLException при проблемах с базой или ограничениями целостности
     */
    public void replaceAssignments(long groupId, Set<Long> desiredIds) throws SQLException {
        Objects.requireNonNull(desiredIds, "desiredIds");
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                Set<Long> currentIds = new HashSet<>();
                try (PreparedStatement query = connection.prepareStatement(
                        "SELECT discipline_id FROM group_disciplines WHERE group_id = ?")) {
                    query.setLong(1, groupId);
                    try (ResultSet result = query.executeQuery()) {
                        while (result.next()) currentIds.add(result.getLong(1));
                    }
                }

                try (PreparedStatement delete = connection.prepareStatement(
                        "DELETE FROM group_disciplines WHERE group_id = ? AND discipline_id = ?")) {
                    for (long id : currentIds) {
                        if (!desiredIds.contains(id)) {
                            delete.setLong(1, groupId);
                            delete.setLong(2, id);
                            delete.executeUpdate();
                        }
                    }
                }
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO group_disciplines(group_id, discipline_id) VALUES (?, ?)")) {
                    for (long id : desiredIds) {
                        if (!currentIds.contains(id)) {
                            insert.setLong(1, groupId);
                            insert.setLong(2, id);
                            insert.executeUpdate();
                        }
                    }
                }
                connection.commit();
                LOGGER.info("Назначения дисциплин сохранены");
            } catch (SQLException | RuntimeException exception) {
                Database.rollback(connection, exception);
                throw exception;
            }
        }
    }

    /**
     * Выполняет параметризованный запрос добавления названия.
     * @param sql статический SQL-запрос со знаком параметра для названия
     * @param name название справочной записи
     * @throws SQLException при ошибке SQLite
     */
    private void executeNameInsert(String sql, String name) throws SQLException {
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, validatedName(name));
            statement.executeUpdate();
        }
    }

    /**
     * Выполняет параметризованный запрос переименования записи.
     * @param sql статический SQL-запрос обновления названия
     * @param id идентификатор записи
     * @param name название справочной записи
     * @throws SQLException при ошибке SQLite
     */
    private void executeRename(String sql, long id, String name) throws SQLException {
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, validatedName(name));
            statement.setLong(2, id);
            statement.executeUpdate();
        }
    }

    /**
     * Проверяет и нормализует название справочника.
     * @return очищенное название длиной от 1 до 100 символов
     * @param name название справочной записи
     */
    private String validatedName(String name) {
        String trimmed = Objects.requireNonNullElse(name, "").trim();
        if (trimmed.isEmpty() || trimmed.length() > 100) {
            throw new IllegalArgumentException("Введите название от 1 до 100 символов.");
        }
        return trimmed;
    }
}

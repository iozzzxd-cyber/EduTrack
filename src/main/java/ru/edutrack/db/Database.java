package ru.edutrack.db;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;

/** Открывает локальную SQLite-базу и создаёт таблицы при первом запуске. */
public final class Database {
    private static final Logger LOGGER = LogManager.getLogger(Database.class);
    private final Path file;

    /**
     * Создаёт объект доступа к данным.
     * @param file путь к файлу базы данных; каталог будет создан автоматически
     */
    public Database(Path file) {
        this.file = Objects.requireNonNull(file).toAbsolutePath().normalize();
    }

    /**
     * Создаёт справочники и связи, сохраняя существующие данные.
     * @throws SQLException при ошибке SQLite
     * @throws IOException при ошибке файлового ввода-вывода
     */
    public void initialize() throws SQLException, IOException {
        Files.createDirectories(file.getParent());
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            createCatalogTables(statement);
            createPracticalTables(statement);
            createAttendanceTables(statement);
            restoreStudentRoster(statement);
        }
        LOGGER.info("База данных SQLite подготовлена");
    }

    /**
     * Возвращает ранее архивированные записи в единый список, не меняя ID и результаты.
     * @param statement объект выполнения SQL-команд
     * @throws SQLException при ошибке SQLite
     */
    private void restoreStudentRoster(Statement statement) throws SQLException {
        statement.executeUpdate("UPDATE students SET active = 1 WHERE active = 0");
    }

    /**
     * Создаёт справочники и таблицу студентов.
     * @param statement объект выполнения SQL-команд
     * @throws SQLException при ошибке SQLite
     */
    private void createCatalogTables(Statement statement) throws SQLException {
        statement.executeUpdate("""
                CREATE TABLE IF NOT EXISTS study_groups (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(name)) > 0)
                )
                """);
        statement.executeUpdate("""
                CREATE TABLE IF NOT EXISTS disciplines (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(name)) > 0)
                )
                """);
        statement.executeUpdate("""
                CREATE TABLE IF NOT EXISTS group_disciplines (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  group_id INTEGER NOT NULL REFERENCES study_groups(id) ON DELETE RESTRICT,
                  discipline_id INTEGER NOT NULL REFERENCES disciplines(id) ON DELETE RESTRICT,
                  UNIQUE (group_id, discipline_id)
                )
                """);
        statement.executeUpdate("""
                CREATE TABLE IF NOT EXISTS students (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  group_id INTEGER NOT NULL REFERENCES study_groups(id) ON DELETE RESTRICT,
                  full_name TEXT NOT NULL CHECK(length(trim(full_name)) > 0),
                  active INTEGER NOT NULL DEFAULT 1 CHECK(active IN (0, 1)),
                  UNIQUE (group_id, full_name)
                )
                """);
        // Миграция: в старых версиях EduTrack колонка active отсутствовала.
        boolean hasActive = false;
        try (var columns = statement.executeQuery("PRAGMA table_info(students)")) {
            while (columns.next()) {
                if ("active".equalsIgnoreCase(columns.getString("name"))) hasActive = true;
            }
        }
        if (!hasActive) {
            statement.executeUpdate("ALTER TABLE students ADD COLUMN active INTEGER NOT NULL DEFAULT 1 CHECK(active IN (0, 1))");
        }
    }

    /**
     * Создаёт таблицы работ и защит.
     * @param statement объект выполнения SQL-команд
     * @throws SQLException при ошибке SQLite
     */
    private void createPracticalTables(Statement statement) throws SQLException {
        statement.executeUpdate("""
                CREATE TABLE IF NOT EXISTS practical_works (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  group_discipline_id INTEGER NOT NULL
                    REFERENCES group_disciplines(id) ON DELETE RESTRICT,
                  work_number INTEGER NOT NULL CHECK (work_number > 0),
                  title TEXT NOT NULL CHECK(length(trim(title)) > 0),
                  UNIQUE (group_discipline_id, work_number)
                )
                """);
        statement.executeUpdate("""
                CREATE TABLE IF NOT EXISTS practical_work_defenses (
                  work_id INTEGER NOT NULL REFERENCES practical_works(id) ON DELETE RESTRICT,
                  student_id INTEGER NOT NULL REFERENCES students(id) ON DELETE RESTRICT,
                  defended_on TEXT NOT NULL CHECK(length(defended_on) = 10),
                  PRIMARY KEY (work_id, student_id)
                )
                """);
        statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_practical_defenses_student ON practical_work_defenses(student_id)");
    }

    /**
     * Создаёт занятия, отметки и обновляет старую схему.
     * @param statement объект выполнения SQL-команд
     * @throws SQLException при ошибке SQLite
     */
    private void createAttendanceTables(Statement statement) throws SQLException {
        statement.executeUpdate("""
                CREATE TABLE IF NOT EXISTS attendance_lessons (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  group_discipline_id INTEGER NOT NULL
                    REFERENCES group_disciplines(id) ON DELETE RESTRICT,
                  lesson_date TEXT NOT NULL CHECK(length(lesson_date) = 10),
                  UNIQUE(group_discipline_id, lesson_date)
                )
                """);
        // Миграция для существующих баз: старые занятия считаются в статистике.
        boolean hasLessonType = false;
        boolean hasIncluded = false;
        try (var columns = statement.executeQuery("PRAGMA table_info(attendance_lessons)")) {
            while (columns.next()) {
                String name = columns.getString("name");
                if ("lesson_type".equalsIgnoreCase(name)) hasLessonType = true;
                if ("counted_for_attendance".equalsIgnoreCase(name)) hasIncluded = true;
            }
        }
        if (!hasLessonType) {
            statement.executeUpdate("ALTER TABLE attendance_lessons ADD COLUMN lesson_type TEXT NOT NULL DEFAULT 'OTHER' CHECK(lesson_type IN ('LECTURE','PRACTICE','OTHER'))");
        }
        if (!hasIncluded) {
            statement.executeUpdate("ALTER TABLE attendance_lessons ADD COLUMN counted_for_attendance INTEGER NOT NULL DEFAULT 1 CHECK(counted_for_attendance IN (0,1))");
        }
        statement.executeUpdate("""
                CREATE TABLE IF NOT EXISTS attendance_marks (
                  lesson_id INTEGER NOT NULL REFERENCES attendance_lessons(id) ON DELETE RESTRICT,
                  student_id INTEGER NOT NULL REFERENCES students(id) ON DELETE RESTRICT,
                  mark_code TEXT NOT NULL CHECK(mark_code IN ('P', 'A', 'E', 'S')),
                  PRIMARY KEY (lesson_id, student_id)
                )
                """);
        statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_attendance_student ON attendance_marks(student_id)");
    }

    /**
     * Создаёт согласованную копию SQLite перед потенциально разрушительным импортом.
     * SQLite VACUUM INTO формирует резервную копию без изменения рабочей БД.
     * @return путь к новой резервной копии в каталоге data/backups
     * @throws SQLException если копирование не удалось; разрушительный импорт запрещается
     */
    public Path createBackup() throws SQLException {
        return createBackup("import");
    }

    /**
     * Создаёт резервную копию перед операцией, способной удалить данные.
     * @param reason короткая метка операции для имени файла (латиница и подчёркивания)
     * @return путь к созданной резервной копии
     * @throws SQLException если создание копии не удалось
     */
    public Path createBackup(String reason) throws SQLException {
        if (reason == null || !reason.matches("[a-z_]{1,40}")) {
            throw new IllegalArgumentException("Недопустимая метка резервной копии.");
        }
        Path backupDirectory = file.getParent().resolve("backups");
        try {
            Files.createDirectories(backupDirectory);
        } catch (IOException exception) {
            throw new SQLException("Не удалось создать каталог резервных копий.", exception);
        }
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
        Path destination = backupDirectory.resolve(
                "edutrack_before_" + reason + "_" + timestamp + "_" + System.nanoTime() + ".db");
        try (Connection connection = open();
             PreparedStatement backup = connection.prepareStatement("VACUUM INTO ?")) {
            backup.setString(1, destination.toString());
            backup.execute();
        }
        LOGGER.info("Резервная копия базы данных создана");
        return destination;
    }

    /**
     * Откатывает транзакцию, сохраняя исходную причину ошибки.
     * @param connection открытое соединение SQLite
     * @param failure исходная причина ошибки
     */
    static void rollback(Connection connection, Exception failure) {
        try {
            connection.rollback();
            LOGGER.warn("Транзакция отменена: {}", failure.getClass().getSimpleName());
        } catch (SQLException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
            LOGGER.error("Не удалось откатить транзакцию: {}", rollbackFailure.getClass().getSimpleName());
        }
    }

    /**
     * Открывает новое соединение и включает проверку внешних ключей.
     * Вызывающая сторона обязана закрыть соединение (try-with-resources).
     * @return JDBC-соединение с SQLite
     * @throws SQLException при ошибке доступа к базе данных
     */
    public Connection open() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA busy_timeout = 5000");
        } catch (SQLException exception) {
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                exception.addSuppressed(closeFailure);
            }
            throw exception;
        }
        return connection;
    }
}

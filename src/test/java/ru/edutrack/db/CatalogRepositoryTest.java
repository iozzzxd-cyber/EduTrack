package ru.edutrack.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Проверяет хранение учебных справочников без графического интерфейса. */
class CatalogRepositoryTest {
    @TempDir Path temporaryDirectory;
    private CatalogRepository repository;
    private Database database;

    /** Создаёт новую пустую базу данных для каждого теста. */
    @BeforeEach
    void setUp() throws Exception {
        database = new Database(temporaryDirectory.resolve("test.db"));
        database.initialize();
        repository = new CatalogRepository(database);
    }

    /** Проверяет сохранение и переименование группы. */
    @Test
    void createsAndRenamesGroup() throws Exception {
        repository.addGroup("ИБ-2515");
        long id = repository.findGroups().getFirst().id();
        repository.renameGroup(id, "ИБ-2516");
        assertEquals("ИБ-2516", repository.findGroups().getFirst().name());
    }

    /** Проверяет, что каждой группе доступны только назначенные дисциплины. */
    @Test
    void linksDisciplinesToSpecificGroup() throws Exception {
        repository.addGroup("ИБ-101");
        repository.addGroup("ИБ-102");
        repository.addDiscipline("Java");
        long first = repository.findGroups().get(0).id();
        long second = repository.findGroups().get(1).id();
        long discipline = repository.findDisciplines().getFirst().id();

        repository.setAssignment(first, discipline, true);
        assertEquals(1, repository.findDisciplinesForGroup(first).size());
        assertTrue(repository.findDisciplinesForGroup(second).isEmpty());
        repository.setAssignment(first, discipline, false);
        assertTrue(repository.findDisciplinesForGroup(first).isEmpty());
    }

    /** Не позволяет создать две группы с одинаковыми названиями без учёта регистра. */
    @Test
    void rejectsDuplicateGroupName() throws Exception {
        repository.addGroup("GROUP-101");
        assertThrows(SQLException.class, () -> repository.addGroup("group-101"));
    }

    /** Не допускает пустых названий учебных дисциплин. */
    @Test
    void rejectsBlankDisciplineName() {
        assertThrows(IllegalArgumentException.class,
                () -> repository.addDiscipline("  "));
    }

    /** Неиспользуемую группу можно удалить без затрагивания справочника дисциплин. */
    @Test
    void deletesUnusedGroupAndItsAssignments() throws Exception {
        repository.addGroup("ИБ-101");
        repository.addGroup("ИБ-102");
        repository.addDiscipline("Java");
        long group = repository.findGroups().stream().filter(g -> g.name().equals("ИБ-101"))
                .findFirst().orElseThrow().id();
        long other = repository.findGroups().stream().filter(g -> g.name().equals("ИБ-102"))
                .findFirst().orElseThrow().id();
        long java = repository.findDisciplines().getFirst().id();
        repository.setAssignment(group, java, true);
        repository.setAssignment(other, java, true);

        repository.deleteGroup(group);
        assertEquals(1, repository.findGroups().size());
        assertEquals(Set.of(java), repository.findAssignedDisciplineIds(other));
        assertEquals(1, repository.findDisciplines().size());
    }

    /** Удаление группы удаляет её студентов и назначения. */
    @Test
    void deletesGroupWithStudents() throws Exception {
        repository.addGroup("ИБ-101");
        repository.addDiscipline("Java");
        long group = repository.findGroups().getFirst().id();
        long java = repository.findDisciplines().getFirst().id();
        repository.setAssignment(group, java, true);
        try (Connection connection = database.open();
             PreparedStatement stmt = connection.prepareStatement(
                     "INSERT INTO students(group_id, full_name) VALUES (?, ?)") ) {
            stmt.setLong(1, group);
            stmt.setString(2, "Иванов Иван");
            stmt.executeUpdate();
        }
        repository.deleteGroup(group);
        assertTrue(repository.findGroups().isEmpty());
        assertTrue(repository.findAssignedDisciplineIds(group).isEmpty());
        assertTrue(new StudentRepository(database).findStudents(group, true).isEmpty());
        assertEquals(1, repository.findDisciplines().size());
    }

    /** Практические работы удаляются вместе с группой. */
    @Test
    void deletesGroupWithPracticalWork() throws Exception {
        repository.addGroup("ИБ-101");
        repository.addDiscipline("Java");
        long group = repository.findGroups().getFirst().id();
        long java = repository.findDisciplines().getFirst().id();
        repository.setAssignment(group, java, true);
        try (Connection connection = database.open();
             PreparedStatement stmt = connection.prepareStatement("""
                     INSERT INTO practical_works(group_discipline_id, work_number, title)
                     SELECT id, 1, 'Первая работа' FROM group_disciplines
                     WHERE group_id = ? AND discipline_id = ?
                     """)) {
            stmt.setLong(1, group);
            stmt.setLong(2, java);
            stmt.executeUpdate();
        }
        repository.deleteGroup(group);
        assertTrue(repository.findAssignedDisciplineIds(group).isEmpty());
        assertTrue(repository.findGroups().isEmpty());
    }

    /** Удаление неиспользуемой дисциплины снимает назначения, не удаляя группы. */
    @Test
    void deletesUnusedDiscipline() throws Exception {
        repository.addGroup("ИБ-101");
        repository.addDiscipline("Java");
        long group = repository.findGroups().getFirst().id();
        long java = repository.findDisciplines().getFirst().id();
        repository.setAssignment(group, java, true);
        repository.deleteDiscipline(java);
        assertTrue(repository.findDisciplines().isEmpty());
        assertTrue(repository.findAssignedDisciplineIds(group).isEmpty());
        assertEquals(1, repository.findGroups().size());
    }

    /** Проверяет сохранение полного набора дисциплин без изменения других групп. */
    @Test
    void replacesAllAssignmentsInOneGroup() throws Exception {
        repository.addGroup("ИБ-101");
        repository.addGroup("ИБ-102");
        repository.addDiscipline("Java");
        repository.addDiscipline("Linux");
        repository.addDiscipline("SQL");
        long group1 = repository.findGroups().get(0).id();
        long group2 = repository.findGroups().get(1).id();
        long java = repository.findDisciplines().stream().filter(d -> d.name().equals("Java"))
                .findFirst().orElseThrow().id();
        long linux = repository.findDisciplines().stream().filter(d -> d.name().equals("Linux"))
                .findFirst().orElseThrow().id();
        long sql = repository.findDisciplines().stream().filter(d -> d.name().equals("SQL"))
                .findFirst().orElseThrow().id();
        repository.setAssignment(group1, java, true);
        repository.setAssignment(group2, java, true);

        repository.replaceAssignments(group1, Set.of(linux, sql));
        assertEquals(Set.of(linux, sql), repository.findAssignedDisciplineIds(group1));
        assertEquals(Set.of(java), repository.findAssignedDisciplineIds(group2));
    }

    /** При ошибке ограничения внешнего ключа все изменения откатываются. */
    @Test
    void rollsBackAssignmentChangesWhenWorkReferencesLink() throws Exception {
        repository.addGroup("ИБ-101");
        repository.addDiscipline("Java");
        repository.addDiscipline("Linux");
        long group = repository.findGroups().getFirst().id();
        long java = repository.findDisciplines().stream().filter(d -> d.name().equals("Java"))
                .findFirst().orElseThrow().id();
        long linux = repository.findDisciplines().stream().filter(d -> d.name().equals("Linux"))
                .findFirst().orElseThrow().id();
        repository.setAssignment(group, java, true);

        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO practical_works(group_discipline_id, work_number, title)
                     SELECT id, 1, 'Практическая работа 1'
                       FROM group_disciplines WHERE group_id = ? AND discipline_id = ?
                     """)) {
            statement.setLong(1, group);
            statement.setLong(2, java);
            statement.executeUpdate();
        }

        assertThrows(SQLException.class,
                () -> repository.replaceAssignments(group, Set.of(linux)));
        assertEquals(Set.of(java), repository.findAssignedDisciplineIds(group));

        // Сохранение с неизменной используемой связью должно работать.
        repository.replaceAssignments(group, Set.of(java, linux));
        assertEquals(Set.of(java, linux), repository.findAssignedDisciplineIds(group));
    }

}

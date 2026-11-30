package ru.edutrack.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Сценарии назначения работ группе, ведения защит и защиты истории от удаления. */
class PracticalRepositoryTest {
    @TempDir Path directory;
    private Database database;
    private PracticalRepository repository;

    @BeforeEach void prepare() throws Exception {
        database = new Database(directory.resolve("practicals.db"));
        database.initialize();
        try (Connection connection = database.open(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO study_groups(name) VALUES ('ИБ-2515'), ('ИБ-2513')");
            statement.executeUpdate("INSERT INTO disciplines(name) VALUES ('Java'), ('Linux')");
            statement.executeUpdate("INSERT INTO group_disciplines(group_id, discipline_id) VALUES (1, 1), (2, 1), (1, 2)");
            statement.executeUpdate("INSERT INTO students(group_id, full_name) VALUES (1, 'Иванов Иван'), (2, 'Петров Пётр')");
        }
        repository = new PracticalRepository(database);
    }

    @Test void listIsSpecificToGroupAndDiscipline() throws Exception {
        repository.saveWorks(1, 1, List.of(), List.of(
                new PracticalRepository.WorkDraft(null, "Файлы"),
                new PracticalRepository.WorkDraft(null, "Исключения")));
        assertEquals(2, repository.findWorks(1, 1).size());
        assertTrue(repository.findWorks(2, 1).isEmpty());
        assertTrue(repository.findWorks(1, 2).isEmpty());
    }

    @Test void renameAndDeleteRenumbersWithoutChangingRetainedId() throws Exception {
        repository.saveWorks(1, 1, List.of(), List.of(
                new PracticalRepository.WorkDraft(null, "Работа А"),
                new PracticalRepository.WorkDraft(null, "Работа Б")));
        var before = repository.findWorks(1, 1);
        repository.saveWorks(1, 1, before, List.of(
                new PracticalRepository.WorkDraft(before.get(1).id(), "Обновлённая работа")));
        var after = repository.findWorks(1, 1);
        assertEquals(1, after.size());
        assertEquals(before.get(1).id(), after.getFirst().id());
        assertEquals(1, after.getFirst().number());
        assertEquals("Обновлённая работа", after.getFirst().title());
    }

    @Test void defensesAreSavedAndDeletionWithHistoryIsBlocked() throws Exception {
        repository.saveWorks(1, 1, List.of(), List.of(new PracticalRepository.WorkDraft(null, "Лабораторная 1")));
        var saved = repository.findWorks(1, 1);
        long workId = saved.getFirst().id();
        LocalDate date = LocalDate.now().minusDays(1);
        repository.saveDefenses(1, 1, workId, Map.of(), Map.of(1L, date));
        assertEquals(Map.of(1L, date), repository.findDefenses(workId));
        assertThrows(SQLException.class, () -> repository.saveWorks(1, 1, saved, List.of()));
        assertEquals(1, repository.findWorks(1, 1).size());
        assertEquals(Map.of(1L, date), repository.findDefenses(workId));
    }

    @Test void cannotAssignAnotherGroupsStudent() throws Exception {
        repository.saveWorks(1, 1, List.of(), List.of(new PracticalRepository.WorkDraft(null, "Работа")));
        long workId = repository.findWorks(1, 1).getFirst().id();
        assertThrows(SQLException.class, () -> repository.saveDefenses(1, 1, workId,
                Map.of(), Map.of(2L, LocalDate.now().minusDays(1))));
        assertTrue(repository.findDefenses(workId).isEmpty());
    }

    @Test void invalidDefenseDataDoesNotChangeStoredDate() throws Exception {
        repository.saveWorks(1, 1, List.of(), List.of(new PracticalRepository.WorkDraft(null, "Работа")));
        long workId = repository.findWorks(1, 1).getFirst().id();
        Map<Long, LocalDate> saved = Map.of(1L, LocalDate.now().minusDays(1));
        repository.saveDefenses(1, 1, workId, Map.of(), saved);

        Map<Long, LocalDate> invalidId = new HashMap<>(saved);
        invalidId.put(null, LocalDate.now());
        assertThrows(IllegalArgumentException.class,
                () -> repository.saveDefenses(1, 1, workId, saved, invalidId));
        assertThrows(IllegalArgumentException.class,
                () -> repository.saveDefenses(1, 1, workId, saved, Map.of(1L, LocalDate.now().plusDays(1))));
        assertEquals(saved, repository.findDefenses(workId));
    }

    @Test void staleDraftCannotOverwriteCurrentWorks() throws Exception {
        repository.saveWorks(1, 1, List.of(), List.of(new PracticalRepository.WorkDraft(null, "Работа")));
        var old = repository.findWorks(1, 1);
        repository.saveWorks(1, 1, old, List.of(new PracticalRepository.WorkDraft(old.getFirst().id(), "Новое название")));
        assertThrows(SQLException.class, () -> repository.saveWorks(1, 1, old,
                List.of(new PracticalRepository.WorkDraft(old.getFirst().id(), "Старое название"))));
        assertEquals("Новое название", repository.findWorks(1, 1).getFirst().title());
    }
    @Test void copiesWorkTitlesButNeverStudentsDefenseRecords() throws Exception {
        repository.saveWorks(1, 1, List.of(), List.of(
                new PracticalRepository.WorkDraft(null, "Лабораторная №1"),
                new PracticalRepository.WorkDraft(null, "Лабораторная №2")));
        var source = repository.findWorks(1, 1);
        repository.saveDefenses(1, 1, source.getFirst().id(), Map.of(),
                Map.of(1L, LocalDate.now()));
        List<Long> ids = source.stream().map(PracticalRepository.Work::id).toList();
        var copied = repository.copyWorks(1, 1, 2, 1, ids);
        assertEquals(2, copied.copied());
        assertEquals(0, copied.skipped());
        var target = repository.findWorks(2, 1);
        assertEquals(2, target.size());
        assertEquals("Лабораторная №1", target.getFirst().title());
        assertTrue(repository.findDefenses(target.getFirst().id()).isEmpty());
        assertNotEquals(source.getFirst().id(), target.getFirst().id());
        var second = repository.copyWorks(1, 1, 2, 1, ids);
        assertEquals(0, second.copied());
        assertEquals(2, second.skipped());
        assertEquals(2, repository.findWorks(2, 1).size());
        assertThrows(IllegalArgumentException.class, () -> repository.copyWorks(1, 1, 1, 1, ids));
        assertThrows(SQLException.class, () -> repository.copyWorks(1, 1, 2, 1, List.of(999L)));
        assertEquals(2, repository.findWorks(2, 1).size());
    }

    /** Разные даты защит сохраняются независимо для каждого студента и работы. */
    @Test void defenseDatesStayIndependentAcrossStudentsAndWorks() throws Exception {
        try (Connection connection = database.open(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO students(id, group_id, full_name) VALUES (3, 1, 'Сидоров Сергей')");
        }
        repository.saveWorks(1, 1, List.of(), List.of(
                new PracticalRepository.WorkDraft(null, "Работа А"),
                new PracticalRepository.WorkDraft(null, "Работа Б")));
        var works = repository.findWorks(1, 1);
        long first = works.get(0).id();
        long second = works.get(1).id();
        LocalDate today = LocalDate.now();
        Map<Long, LocalDate> firstDates = Map.of(1L, today.minusDays(3), 3L, today.minusDays(2));
        Map<Long, LocalDate> secondDates = Map.of(1L, today.minusDays(1));
        repository.saveDefenses(1, 1, first, Map.of(), firstDates);
        repository.saveDefenses(1, 1, second, Map.of(), secondDates);

        var reopened = new PracticalRepository(database);
        assertEquals(firstDates, reopened.findDefenses(first));
        assertEquals(secondDates, reopened.findDefenses(second));
        Map<Long, LocalDate> edited = Map.of(1L, today.minusDays(3), 3L, today);
        reopened.saveDefenses(1, 1, first, firstDates, edited);
        assertEquals(edited, repository.findDefenses(first));
        assertEquals(secondDates, repository.findDefenses(second));
    }

}

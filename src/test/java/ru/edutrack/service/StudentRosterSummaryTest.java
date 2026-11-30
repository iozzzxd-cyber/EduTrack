package ru.edutrack.service;

import org.junit.jupiter.api.Test;
import ru.edutrack.model.Student;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Проверяет вычисления, используемые в разделе «Статистика». */
class StudentRosterSummaryTest {
    /** Поиск в пустом списке возвращает пустой результат. */
    @Test
    void emptyListReturnsNoResults() {
        assertEquals(List.of(), StudentRosterSummary.filterByName(List.of(), "Иванов"));
    }

    /** Студенты всегда отображаются по алфавиту независимо от порядка CSV и ID. */
    @Test
    void sortsRussianNamesBeforeNumbering() {
        List<Student> people = List.of(
                new Student(9, 42, "Сидоров Максим", true),
                new Student(4, 42, "Иванов Иван", true),
                new Student(2, 42, "Петрова Анна", true),
                new Student(1, 42, "Кузнецова Елена", true));
        assertEquals(List.of("Иванов Иван", "Кузнецова Елена", "Петрова Анна", "Сидоров Максим"),
                StudentRosterSummary.filterByName(people, "").stream()
                        .map(Student::fullName).toList());
    }

    /** Поиск оставляет результаты в алфавитном порядке, не по ID. */
    @Test
    void keepsSearchResultsAlphabetical() {
        List<Student> people = List.of(
                new Student(1, 42, "Смирнова Мария", true),
                new Student(2, 42, "Сидорова Мария", false),
                new Student(3, 42, "Соколова Мария", true));
        assertEquals(List.of("Сидорова Мария", "Смирнова Мария", "Соколова Мария"),
                StudentRosterSummary.filterByName(people, "Мария").stream()
                        .map(Student::fullName).toList());
    }

    /** Поиск не зависит от регистра кириллицы и лишних пробелов. */
    @Test
    void searchesCyrillicNames() {
        List<Student> people = List.of(
                new Student(1, 42, "Иванов Иван Иванович", true),
                new Student(2, 42, "Петрова Анна Сергеевна", false));
        assertEquals(1, StudentRosterSummary.filterByName(people, "  пЕТРОВА ").size());
        assertEquals(2, StudentRosterSummary.filterByName(people, "").size());
        assertEquals(2, StudentRosterSummary.filterByName(people, null).size());
        assertEquals(0, StudentRosterSummary.filterByName(people, "Смирнов").size());
    }
}

package ru.edutrack.service;

import ru.edutrack.model.Student;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Простые вычисления над списком студентов без доступа к интерфейсу и SQL. */
public final class StudentRosterSummary {
    /**
     * Запрещает создание служебного класса.
     */
    private StudentRosterSummary() {
    }

    /**
     * Ищет студентов по части ФИО без учёта регистра.
     * @param students исходные записи
     * @param query текст поиска, может быть пустым или null
     * @return новый список в русском алфавитном порядке
     */
    public static List<Student> filterByName(List<Student> students, String query) {
        String normalized = normalize(query);
        // Collator корректно упорядочивает кириллические ФИО, в том числе букву «Ё».
        // Не полагаемся на порядок строк в CSV или на сортировку SQLite по Unicode.
        Comparator<Student> byName = RussianNameOrder.byName(Student::fullName)
                .thenComparingLong(Student::id);
        return Objects.requireNonNull(students).stream()
                .filter(student -> normalize(student.fullName()).contains(normalized))
                .sorted(byName)
                .toList();
    }

    /**
     * Убирает лишние пробелы и переводит строку в нижний регистр.
     * @param value поисковый запрос или ФИО
     * @return нормализованная строка поиска
     */
    private static String normalize(String value) {
        if (value == null) return "";
        return value.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}

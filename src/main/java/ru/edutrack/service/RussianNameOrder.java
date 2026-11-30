package ru.edutrack.service;

import java.text.Collator;
import java.util.Comparator;
import java.util.Locale;
import java.util.function.Function;

/** Общий порядок сортировки русских ФИО. */
public final class RussianNameOrder {
    /**
     * Запрещает создание экземпляров служебного класса сортировки.
     */
    private RussianNameOrder() {
    }

    /**
     * Создаёт компаратор ФИО без учёта регистра.
     * @param <T> тип элемента коллекции или строки таблицы
     * @param fullName функция получения ФИО из элемента
     * @return компаратор для сортировки по ФИО
     */
    public static <T> Comparator<T> byName(Function<T, String> fullName) {
        Collator alphabet = Collator.getInstance(Locale.forLanguageTag("ru-RU"));
        alphabet.setStrength(Collator.PRIMARY);
        return Comparator.comparing(fullName, alphabet);
    }
}

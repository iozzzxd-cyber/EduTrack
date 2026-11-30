package ru.edutrack.model;

/**
 * Запись учебной дисциплины.
 * @param id идентификатор записи
 * @param name название дисциплины
 */
public record Discipline(long id, String name) {
    /**
     * Возвращает название дисциплины для выпадающих списков.
     * @return строковое представление объекта для интерфейса
     */
    @Override
    public String toString() {
        return name;
    }
}

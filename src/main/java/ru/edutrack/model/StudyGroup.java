package ru.edutrack.model;

/**
 * Запись учебной группы.
 * @param id идентификатор записи
 * @param name название учебной группы
 */
public record StudyGroup(long id, String name) {
    /**
     * Возвращает читаемое представление группы для выпадающих списков.
     * @return строковое представление объекта для интерфейса
     */
    @Override
    public String toString() {
        return name;
    }
}

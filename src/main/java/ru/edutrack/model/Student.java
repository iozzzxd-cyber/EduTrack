package ru.edutrack.model;

/**
 * Запись студента, закреплённого за учебной группой.
 * @param id идентификатор записи
 * @param groupId идентификатор учебной группы
 * @param fullName ФИО студента
 * @param active признак активной записи для совместимости со старой базой
 */
public record Student(long id, long groupId, String fullName, boolean active) {
    /**
     * Читаемое название для списков приложения.
     * @return строковое представление объекта для интерфейса
     */
    @Override
    public String toString() {
        return fullName;
    }
}

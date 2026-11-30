package ru.edutrack.ui;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.Pos;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.input.MouseEvent;

/** Общие столбцы таблиц учебного журнала. */
final class TableColumns {
    /**
     * Запрещает создание экземпляров служебного класса столбцов таблиц.
     */
    private TableColumns() {
    }

    /**
     * Запрещает выделение строк в обзорной таблице, не отключая прокрутку и подсказки.
     * @param <T> тип элемента коллекции или строки таблицы
     * @param table настраиваемая таблица
     */
    static <T> void makeReadOnly(TableView<T> table) {
        table.setEditable(false);
        table.setFocusTraversable(false);
        table.setStyle("-fx-focus-color: transparent; -fx-faint-focus-color: transparent;");
        table.setRowFactory(ignored -> {
            TableRow<T> row = new TableRow<>();
            row.addEventFilter(MouseEvent.MOUSE_PRESSED, MouseEvent::consume);
            row.addEventFilter(MouseEvent.MOUSE_RELEASED, MouseEvent::consume);
            row.addEventFilter(MouseEvent.MOUSE_CLICKED, MouseEvent::consume);
            return row;
        });
    }

    /**
     * Возвращает столбец с динамической нумерацией строк от единицы.
     * @param <T> тип элемента коллекции или строки таблицы
     * @return настроенный столбец таблицы
     */
    static <T> TableColumn<T, T> rowNumber() {
        TableColumn<T, T> column = new TableColumn<>("№");
        column.setCellValueFactory(data -> new ReadOnlyObjectWrapper<>(data.getValue()));
        column.setCellFactory(value -> new TableCell<>() {
            /**
             * Обновляет ячейку, очищая её при отсутствии данных.
             * @param item элемент текущей ячейки
             * @param empty признак пустой ячейки
             */
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : Integer.toString(getIndex() + 1));
                setAlignment(Pos.CENTER);
            }
        });
        return column;
    }
}

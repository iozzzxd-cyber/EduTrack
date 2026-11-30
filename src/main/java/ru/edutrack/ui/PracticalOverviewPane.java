package ru.edutrack.ui;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import ru.edutrack.db.PracticalRepository;
import ru.edutrack.db.PracticalRepository.Work;
import ru.edutrack.db.StudentRepository;
import ru.edutrack.model.Discipline;
import ru.edutrack.model.Student;
import ru.edutrack.model.StudyGroup;
import ru.edutrack.service.RussianNameOrder;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Общий журнал сохранённых защит студентов выбранной группы и дисциплины. */
final class PracticalOverviewPane extends VBox {
    private static final double NUMBER_WIDTH = 50;
    private static final double NAME_MIN_WIDTH = 230;
    private static final double WORK_WIDTH = 74;
    private static final double TOTAL_WIDTH = 128;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final PracticalRepository repository;
    private final StudentRepository students;
    private final TableView<OverviewRow> table = new TableView<>();
    private final Label description = new Label();
    private TableColumn<OverviewRow, String> nameColumn;
    private int workCount;

    /**
     * Данные студента в общем журнале.
     * @param student студент
     * @param defenses даты защит по идентификаторам работ
     */
    private record OverviewRow(Student student, Map<Long, LocalDate> defenses) {}

    /**
     * Дата защиты в ячейке общего журнала.
     * @param date дата защиты или null при отсутствии защиты
     */
    private record DefenseStatus(LocalDate date) {}

    /**
     * Создаёт таблицу общего журнала без возможности редактирования.
     * @param repository хранилище данных
     * @param students хранилище студентов
     */
    PracticalOverviewPane(PracticalRepository repository, StudentRepository students) {
        this.repository = Objects.requireNonNull(repository);
        this.students = Objects.requireNonNull(students);
        setSpacing(12);
        getStyleClass().add("white-card");
        description.getStyleClass().add("hint-text");
        description.setWrapText(true);
        table.getStyleClass().add("attendance-table");
        table.setPlaceholder(new Label("Нет студентов для отображения."));
        TableColumns.makeReadOnly(table);
        table.setPrefHeight(540);
        table.setMinWidth(0);
        table.setMaxWidth(Double.MAX_VALUE);
        table.widthProperty().addListener((observable, oldWidth, newWidth) -> updateColumnSizing());
        VBox.setVgrow(table, Priority.ALWAYS);
        getChildren().addAll(description, table);
    }

    /**
     * Перечитывает сохранённые результаты только для текущей группы и дисциплины.
     * @param group выбранная учебная группа
     * @param discipline выбранная дисциплина
     * @throws SQLException при ошибке SQLite
     */
    void reload(StudyGroup group, Discipline discipline) throws SQLException {
        nameColumn = null;
        table.getColumns().clear();
        table.getItems().clear();
        description.setText("Сначала выберите группу и дисциплину на главной странице.");
        if (group == null || discipline == null) return;

        description.setText("Не удалось загрузить результаты защит.");
        List<Work> works = repository.findWorks(group.id(), discipline.id());
        List<Student> active = students.findStudents(group.id(), false).stream()
                .sorted(RussianNameOrder.byName(Student::fullName)).toList();
        List<OverviewRow> rows = loadRows(active, works);
        workCount = works.size();
        configureColumns(works);
        table.setItems(FXCollections.observableArrayList(rows));
        updateColumnSizing();
        description.setText("Студентов: " + active.size() + ". Практических работ: " + workCount +
                ". Зелёная галочка — работа защищена, пустая серая ячейка — не защищена. " +
                "Для редактирования откройте вкладку «По работе»." +
                (works.isEmpty() ? " Добавьте работы через шестерёнку на главной странице." : ""));
    }

    /**
     * Собирает даты защит студентов по всем назначенным работам.
     * @param active студенты группы, включённые в журнал
     * @param works список назначенных работ
     * @return строки общего журнала с датами защит
     * @throws SQLException при ошибке SQLite
     */
    private List<OverviewRow> loadRows(List<Student> active, List<Work> works) throws SQLException {
        Map<Long, Map<Long, LocalDate>> byWork = new HashMap<>();
        for (Work work : works) {
            byWork.put(work.id(), repository.findDefenses(work.id()));
        }
        List<OverviewRow> result = new ArrayList<>();
        for (Student student : active) {
            Map<Long, LocalDate> defenses = new HashMap<>();
            for (Work work : works) {
                LocalDate date = byWork.get(work.id()).get(student.id());
                if (date != null) defenses.put(work.id(), date);
            }
            result.add(new OverviewRow(student, defenses));
        }
        return result;
    }

    /**
     * Создаёт нумерацию, ФИО, столбцы работ и итог защит.
     * @param works список назначенных работ
     */
    private void configureColumns(List<Work> works) {
        TableColumn<OverviewRow, OverviewRow> number = TableColumns.rowNumber();
        setFixedWidth(number, NUMBER_WIDTH);
        nameColumn = new TableColumn<>("ФИО студента");
        nameColumn.setCellValueFactory(value -> new ReadOnlyStringWrapper(value.getValue().student().fullName()));
        nameColumn.setMinWidth(NAME_MIN_WIDTH);
        nameColumn.setPrefWidth(290);
        nameColumn.setSortable(false);
        table.getColumns().add(number);
        table.getColumns().add(nameColumn);
        for (Work work : works) {
            table.getColumns().add(createWorkColumn(work));
        }
        table.getColumns().add(createTotalColumn(works.size()));
    }

    /**
     * Создаёт столбец работы с подсказкой о названии и датах защит.
     * @param work выбранная практическая работа
     * @return настроенный столбец таблицы
     */
    private TableColumn<OverviewRow, DefenseStatus> createWorkColumn(Work work) {
        TableColumn<OverviewRow, DefenseStatus> column = new TableColumn<>("№" + work.number());
        Label header = new Label("№" + work.number());
        HelpTooltips.install(header, work.toString(), 340, 300, true);
        column.setText(null);
        column.setGraphic(header);
        setFixedWidth(column, WORK_WIDTH);
        column.setCellValueFactory(value -> new ReadOnlyObjectWrapper<>(
                new DefenseStatus(value.getValue().defenses().get(work.id()))));
        column.setCellFactory(ignored -> new DefenseCell());
        return column;
    }

    /**
     * Создаёт итоговый столбец с количеством защищённых и назначенных работ.
     * @param total общее число назначенных работ
     * @return настроенный столбец таблицы
     */
    private TableColumn<OverviewRow, String> createTotalColumn(int total) {
        TableColumn<OverviewRow, String> column = new TableColumn<>("Защищено");
        setFixedWidth(column, TOTAL_WIDTH);
        column.setCellValueFactory(value -> new ReadOnlyStringWrapper(
                value.getValue().defenses().size() + " из " + total));
        column.setCellFactory(ignored -> new TableCell<>() {
            /**
             * Обновляет ячейку, очищая её при отсутствии данных.
             * @param value текст количества защит
             * @param empty признак пустой ячейки
             */
            @Override
            protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                setAlignment(Pos.CENTER);
                setText(empty ? null : value);
            }
        });
        return column;
    }

    /**
     * Устанавливает компактную неизменяемую ширину служебного столбца.
     * @param column столбец таблицы
     * @param width ширина в пикселях
     */
    private static void setFixedWidth(TableColumn<?, ?> column, double width) {
        column.setMinWidth(width);
        column.setMaxWidth(width);
        column.setPrefWidth(width);
        column.setResizable(false);
        column.setSortable(false);
    }

    /**
     * Растягивает ФИО на свободное место, не отменяя прокрутку длинного журнала.
     */
    private void updateColumnSizing() {
        if (nameColumn == null) return;
        double minimum = NUMBER_WIDTH + NAME_MIN_WIDTH + workCount * WORK_WIDTH + TOTAL_WIDTH;
        if (table.getWidth() >= minimum + 22) {
            if (table.getColumnResizePolicy() != TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN) {
                table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
            }
        } else {
            if (table.getColumnResizePolicy() != TableView.UNCONSTRAINED_RESIZE_POLICY) {
                table.setColumnResizePolicy(TableView.UNCONSTRAINED_RESIZE_POLICY);
            }
            nameColumn.setPrefWidth(NAME_MIN_WIDTH);
        }
    }

    /** Ячейка только для просмотра: зелёная галочка или пустая серая отметка. */
    private static final class DefenseCell extends TableCell<OverviewRow, DefenseStatus> {
        private final Label chip = new Label();
        private final Tooltip dateTooltip = new Tooltip();

        /**
         * Использует существующее оформление цветных отметок журнала.
         */
        private DefenseCell() {
            chip.getStyleClass().add("attendance-mark-chip");
            chip.setAlignment(Pos.CENTER);
            setAlignment(Pos.CENTER);
            dateTooltip.getStyleClass().add("catalog-help-tooltip");
        }

        /**
         * Обновляет отметку и дату при повторном использовании ячейки JavaFX.
         * @param status результат защиты для ячейки
         * @param empty признак пустой ячейки
         */
        @Override
        protected void updateItem(DefenseStatus status, boolean empty) {
            super.updateItem(status, empty);
            chip.setTooltip(null);
            setText(null);
            if (empty || status == null) {
                setGraphic(null);
                return;
            }
            boolean defended = status.date() != null;
            chip.setText(defended ? "✓" : "");
            chip.getStyleClass().removeAll("attendance-mark-present", "attendance-mark-unmarked");
            chip.getStyleClass().add(defended ? "attendance-mark-present" : "attendance-mark-unmarked");
            chip.setAccessibleText(defended ? "Защищена" : "Не защищена");
            if (defended) {
                dateTooltip.setText("Дата защиты: " + status.date().format(DATE));
                chip.setTooltip(dateTooltip);
            }
            setGraphic(chip);
        }
    }
}

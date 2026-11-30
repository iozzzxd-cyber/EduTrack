package ru.edutrack.ui;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import ru.edutrack.db.AttendanceRepository;
import ru.edutrack.db.AttendanceRepository.Lesson;
import ru.edutrack.db.AttendanceRepository.LessonPolicy;
import ru.edutrack.db.AttendanceRepository.LessonType;
import ru.edutrack.model.Discipline;
import ru.edutrack.model.StudyGroup;

import java.sql.SQLException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Настройка типа занятия и включения в процент посещаемости. */
public final class AttendancePolicyPane extends VBox {
    private static final Logger LOGGER = LogManager.getLogger(AttendancePolicyPane.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final AttendanceRepository repository;
    private final Runnable afterSave;
    private final TableView<Row> table = new TableView<>();
    private final Button save = new Button("Сохранить изменения");
    private final Button cancel = new Button("Отмена");
    private final Label note = new Label();
    private StudyGroup group;
    private Discipline discipline;
    private List<Lesson> original = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();

    private static final class Row {
        final long id;
        final String date;
        LessonType type;
        boolean counted;
        /**
         * Создаёт строку настроек занятия из сохранённой записи.
         * @param lesson занятие
         */
        Row(Lesson lesson) {
            id = lesson.id();
            date = lesson.date().format(DATE);
            type = lesson.type();
            counted = lesson.counted();
        }
    }

    /**
     * Создаёт панель настройки учитываемых занятий и обработчик обновления после сохранения.
     * @param repository хранилище данных
     * @param afterSave действие после успешного сохранения
     */
    public AttendancePolicyPane(AttendanceRepository repository, Runnable afterSave) {
        this.repository = Objects.requireNonNull(repository);
        this.afterSave = Objects.requireNonNull(afterSave);
        setSpacing(13);
        getStyleClass().add("white-card");
        Label info = new Label("Настройте, какие занятия участвуют в проценте посещаемости. " +
                "Все отметки по-прежнему сохраняются в общем журнале — даже по исключённым занятиям.");
        info.setWrapText(true);
        info.getStyleClass().add("hint-text");

        TableColumn<Row, String> date = new TableColumn<>("Дата");
        date.setCellValueFactory(value -> new ReadOnlyStringWrapper(value.getValue().date));
        date.setPrefWidth(130);
        date.setSortable(false);
        TableColumn<Row, Row> type = new TableColumn<>("Тип занятия");
        type.setCellValueFactory(value -> new ReadOnlyObjectWrapper<>(value.getValue()));
        type.setCellFactory(column -> new TableCell<>() {
            private final ComboBox<LessonType> box = new ComboBox<>(FXCollections.observableArrayList(LessonType.values()));
            {
                box.setMaxWidth(Double.MAX_VALUE);
                box.setOnAction(event -> {
                    if (getItem() == null || box.getValue() == null) return;
                    getItem().type = box.getValue();
                    refreshButtons();
                });
            }
            /**
             * Обновляет ячейку, очищая её при отсутствии данных.
             * @param row данные текущей ячейки
             * @param empty признак пустой ячейки
             */
            @Override protected void updateItem(Row row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) { setGraphic(null); return; }
                box.setValue(row.type);
                setGraphic(box);
            }
        });
        type.setPrefWidth(240);
        type.setSortable(false);
        TableColumn<Row, Row> counted = new TableColumn<>("Учитывать");
        counted.setCellValueFactory(value -> new ReadOnlyObjectWrapper<>(value.getValue()));
        counted.setCellFactory(column -> new TableCell<>() {
            private final CheckBox check = new CheckBox();
            {
                check.setOnAction(event -> {
                    if (getItem() == null) return;
                    getItem().counted = check.isSelected();
                    refreshButtons();
                });
            }
            /**
             * Обновляет ячейку, очищая её при отсутствии данных.
             * @param row данные текущей ячейки
             * @param empty признак пустой ячейки
             */
            @Override protected void updateItem(Row row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) { setGraphic(null); return; }
                check.setSelected(row.counted);
                setGraphic(check);
                setAlignment(Pos.CENTER);
            }
        });
        counted.setPrefWidth(130);
        counted.setSortable(false);
        table.getColumns().setAll(List.of(date, type, counted));
        table.setPrefHeight(350);
        table.setPlaceholder(new Label("Занятий пока нет."));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        Button all = button("Все занятия", () -> setIncludedFor(row -> true));
        Button onlyLecture = button("Только лекции", () -> setIncludedFor(row -> row.type == LessonType.LECTURE));
        Button allPractices = button("Выбрать все практические", () -> {
            for (Row row : rows) if (row.type == LessonType.PRACTICE) row.counted = true;
            table.refresh(); refreshButtons();
        });
        Button none = button("Снять все", () -> setIncludedFor(row -> false));
        HBox bulk = new HBox(10, all, onlyLecture, allPractices, none);
        bulk.setAlignment(Pos.CENTER_LEFT);
        note.setWrapText(true);
        note.getStyleClass().add("hint-text");
        save.getStyleClass().add("catalog-primary-button");
        cancel.getStyleClass().add("catalog-secondary-button");
        save.setOnAction(event -> saveDraft());
        cancel.setOnAction(event -> discardDraft());
        HBox actions = new HBox(10, cancel, save);
        actions.setAlignment(Pos.CENTER_RIGHT);
        VBox.setVgrow(table, Priority.ALWAYS);
        getChildren().addAll(info, bulk, table, note, actions);
        refreshButtons();
    }

    /**
     * Создаёт кнопку и привязывает к ней переданное действие.
     * @param text отображаемый текст
     * @param onClick действие при нажатии
     * @return настроенный компонент интерфейса
     */
    private Button button(String text, Runnable onClick) {
        Button button = new Button(text);
        button.getStyleClass().add("catalog-secondary-button");
        button.setOnAction(event -> onClick.run());
        return button;
    }
    /**
     * Устанавливает участие занятий в статистике согласно переданному условию.
     * @param predicate условие отбора занятий
     */
    private void setIncludedFor(java.util.function.Predicate<Row> predicate) {
        for (Row row : rows) row.counted = predicate.test(row);
        table.refresh();
        refreshButtons();
    }
    /**
     * Загружает сохранённые данные для выбранной группы и дисциплины и обновляет представление.
     * @param group выбранная учебная группа
     * @param discipline выбранная дисциплина
     * @throws SQLException при ошибке SQLite
     */
    public void reload(StudyGroup group, Discipline discipline) throws SQLException {
        this.group = group;
        this.discipline = discipline;
        original = group == null || discipline == null ? new ArrayList<>()
                : new ArrayList<>(repository.findLessons(group.id(), discipline.id()));
        rows.clear();
        for (Lesson lesson : original) rows.add(new Row(lesson));
        table.setItems(FXCollections.observableArrayList(rows));
        refreshButtons();
    }
    /**
     * Формирует снимок текущих настроек участия занятий и их типов.
     * @return список текущих настроек занятий
     */
    private List<LessonPolicy> desired() {
        return rows.stream().map(row -> new LessonPolicy(row.id, row.type, row.counted)).toList();
    }
    /**
     * Проверяет наличие несохранённых изменений по сравнению с сохранённым состоянием.
     * @return true, если имеются несохранённые изменения
     */
    public boolean hasChanges() {
        if (rows.size() != original.size()) return true;
        for (int i = 0; i < original.size(); i++) {
            Lesson base = original.get(i);
            Row current = rows.get(i);
            if (base.id() != current.id || base.type() != current.type || base.counted() != current.counted) {
                return true;
            }
        }
        return false;
    }
    /**
     * Проверяет несохранённые изменения и разрешает переход только после их сохранения или явной отмены.
     * @return true, если можно продолжить переход; false при отказе или ошибке сохранения
     */
    public boolean resolveUnsavedChanges() {
        if (!hasChanges()) return true;
        ButtonType accept = new ButtonType("Сохранить", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Не сохранять", ButtonBar.ButtonData.NO);
        ButtonType stay = new ButtonType("Продолжить редактирование", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert prompt = new Alert(Alert.AlertType.CONFIRMATION,
                "Есть несохранённые настройки участия занятий в статистике.", accept, discard, stay);
        prompt.setTitle("Настройка посещаемости");
        Optional<ButtonType> answer = prompt.showAndWait();
        if (answer.isEmpty() || answer.get() == stay) return false;
        if (answer.get() == accept) return saveDraft();
        discardDraft();
        return true;
    }
    /**
     * Сохраняет изменения черновика и обновляет представление.
     * @return true, если изменения сохранены или отсутствуют; false при невозможности сохранения
     */
    private boolean saveDraft() {
        if (!hasChanges()) return true;
        if (group == null || discipline == null) return false;
        try {
            repository.saveLessonPolicies(group.id(), discipline.id(), original, desired());
            reload(group, discipline);
            note.setText("Настройки занятий сохранены. Процент посещаемости будет рассчитываться по отмеченным занятиям.");
            afterSave.run();
            return true;
        } catch (SQLException | IllegalArgumentException error) {
            LOGGER.warn("Не удалось сохранить настройки учёта занятий: {}", error.getClass().getSimpleName());
            new Alert(Alert.AlertType.ERROR, "Настройки не сохранены: " + error.getMessage(), ButtonType.OK).showAndWait();
            return false;
        }
    }
    /**
     * Отменяет несохранённые изменения и восстанавливает сохранённые значения.
     */
    private void discardDraft() {
        rows.clear();
        for (Lesson lesson : original) rows.add(new Row(lesson));
        table.setItems(FXCollections.observableArrayList(rows));
        refreshButtons();
        note.setText("Несохранённые настройки отменены.");
    }
    /**
     * Обновляет доступность кнопок сохранения и отмены.
     */
    private void refreshButtons() {
        boolean changed = hasChanges();
        save.setDisable(!changed);
        cancel.setDisable(!changed);
        if (changed) note.setText("Есть несохранённые изменения.");
        else if (rows.isEmpty()) note.setText("Добавьте занятие во вкладке «По занятию».");
        else {
            long included = rows.stream().filter(row -> row.counted).count();
            note.setText("Учитывается занятий: " + included + " из " + rows.size() +
                    ". Лекции, практические и отдельные даты можно выбирать независимо.");
        }
    }
}

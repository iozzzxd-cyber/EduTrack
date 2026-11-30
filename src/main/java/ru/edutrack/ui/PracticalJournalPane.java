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
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import ru.edutrack.db.PracticalRepository;
import ru.edutrack.db.StudentRepository;
import ru.edutrack.model.Discipline;
import ru.edutrack.model.Student;
import ru.edutrack.service.RussianNameOrder;
import ru.edutrack.model.StudyGroup;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Журнал защит практических работ для текущей пары «группа — дисциплина». */
public final class PracticalJournalPane extends VBox {
    private static final Logger LOGGER = LogManager.getLogger(PracticalJournalPane.class);
    private final PracticalRepository repository;
    private final StudentRepository students;
    private final ComboBox<PracticalRepository.Work> workChoice = new ComboBox<>();
    private final TableView<Row> table = new TableView<>();
    private final Label message = new Label();
    private final Button save = new Button("Сохранить изменения");
    private final Button cancel = new Button("Отмена");
    private final List<Row> rows = new ArrayList<>();
    private final Map<Long, LocalDate> original = new HashMap<>();
    private PracticalRepository.Work selectedWork;
    private StudyGroup group;
    private Discipline discipline;
    private boolean selecting;
    private final PracticalOverviewPane overview;
    private final TabPane tabs = new TabPane();
    private Tab overviewTab;
    private Tab byWorkTab;
    private boolean changingTab;

    private static final class Row {
        private final Student student;
        private boolean defended;
        private LocalDate date;
        /**
         * Создаёт строку журнала с датой защиты студента.
         * @param student запись студента
         * @param date дата защиты или null, если работа не защищена
         */
        private Row(Student student, LocalDate date) {
            this.student = student;
            this.defended = date != null;
            this.date = date;
        }
    }

    /**
     * Создаёт журнал практических работ и подключает хранилища результатов и студентов.
     * @param repository хранилище данных
     * @param students хранилище студентов
     */
    public PracticalJournalPane(PracticalRepository repository, StudentRepository students) {
        this.repository = Objects.requireNonNull(repository);
        this.students = Objects.requireNonNull(students);
        this.overview = new PracticalOverviewPane(repository, students);
        build();
    }

    /**
     * Собирает журнал защит практических работ.
     */
    private void build() {
        setSpacing(18);
        getStyleClass().add("statistics-root");
        HBox heading = createHeader();
        Label explanation = createExplanation();
        VBox choice = createWorkChoice();
        configureTable();
        VBox panel = createResultsPanel(choice);
        configureTabs(panel);
        getChildren().addAll(heading, explanation, tabs);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        updateActions();
    }

    /**
     * Создаёт заголовок и пояснение назначения обеих вкладок.
     * @return настроенный компонент интерфейса
     */
    private HBox createHeader() {
        Label heading = new Label("Журнал защит практических работ");
        heading.getStyleClass().add("card-heading");
        Label info = new Label("ⓘ");
        info.getStyleClass().add("catalog-help-icon");
        HelpTooltips.install(info,
                "«Общий журнал» — показывает сохранённые результаты всех практических работ " +
                "студентов группы. Зелёная галочка означает защиту; при наведении видна её дата. " +
                "Столбец «Защищено» показывает количество защищённых работ из общего количества.\n" +
                "«По работе» — позволяет выбрать работу, отметить защитившихся студентов " +
                "и изменить даты защит. Изменения вступают в силу после сохранения.",
                420, 300, true);
        HBox header = new HBox(8, heading, info);
        header.setAlignment(Pos.CENTER_LEFT);
        return header;
    }

    /**
     * Подключает вкладки в стиле журнала посещаемости.
     * @param panel панель интерфейса
     */
    private void configureTabs(VBox panel) {
        overviewTab = new Tab("Общий журнал", overview);
        byWorkTab = new Tab("По работе", panel);
        tabs.getTabs().setAll(overviewTab, byWorkTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getStyleClass().add("attendance-main-tabs");
        tabs.getSelectionModel().selectedItemProperty().addListener(
                (observable, previous, next) -> onTabChanged(previous, next));
    }

    /**
     * При смене вкладки защищает черновик и обновляет сохранённые результаты.
     * @param previous предыдущее сохранённое значение
     * @param next новое выбранное значение
     */
    private void onTabChanged(Tab previous, Tab next) {
        if (changingTab || previous == next) return;
        changingTab = true;
        try {
            if (previous == byWorkTab && !resolveUnsavedChanges()) {
                tabs.getSelectionModel().select(previous);
                return;
            }
            if (next == overviewTab) overview.reload(group, discipline);
        } catch (SQLException failure) {
            LOGGER.warn("Не удалось обновить общий журнал защит: {}", failure.getClass().getSimpleName());
            error("Не удалось обновить общий журнал", failure.getMessage());
        } finally {
            changingTab = false;
        }
    }

    /**
     * Создаёт инструкцию о сохранении защит и настройке списка работ.
     * @return настроенный компонент интерфейса
     */
    private Label createExplanation() {
        Label explanation = new Label("Во вкладке «По работе» выберите работу и отметьте защитившихся студентов. " +
                "Для каждой защиты автоматически устанавливается сегодняшняя дата, которую можно изменить. " +
                "Нажмите «Сохранить изменения», чтобы записать результаты в SQLite.\n" +
                "Для добавления, изменения или удаления практических работ перейдите в раздел «Главная», " +
                "нажмите на значок ⚙ и откройте вкладку «Практические работы».");
        explanation.getStyleClass().add("hint-text");
        explanation.setWrapText(true);
        return explanation;
    }

    /**
     * Настраивает выбор практической работы.
     * @return настроенный компонент интерфейса
     */
    private VBox createWorkChoice() {
        Label choiceLabel = new Label("Практическая работа");
        choiceLabel.getStyleClass().add("field-label");
        workChoice.setPromptText("Выберите практическую работу");
        workChoice.setMaxWidth(Double.MAX_VALUE);
        workChoice.setOnAction(event -> onWorkChosen());
        VBox choice = new VBox(8, choiceLabel, workChoice);
        return choice;
    }

    /**
     * Настраивает столбцы и размеры таблицы защит.
     */
    private void configureTable() {
        TableColumn<Row, Row> number = TableColumns.rowNumber();
        number.setPrefWidth(55);
        number.setMinWidth(52);
        number.setMaxWidth(65);
        number.setResizable(false);
        number.setSortable(false);

        TableColumn<Row, String> fullName = new TableColumn<>("ФИО студента");
        fullName.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().student.fullName()));
        fullName.setPrefWidth(430);
        fullName.setSortable(false);

        TableColumn<Row, Row> defended = createDefendedColumn();
        TableColumn<Row, Row> date = createDateColumn();
        table.getColumns().setAll(List.of(number, fullName, defended, date));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("Выберите работу, чтобы увидеть список студентов."));
        table.setPrefHeight(320);
    }

    /**
     * Создаёт столбец отметок о защите.
     * @return настроенный столбец таблицы
     */
    private TableColumn<Row, Row> createDefendedColumn() {
        TableColumn<Row, Row> defended = new TableColumn<>("Защищена");
        defended.setCellValueFactory(d -> new ReadOnlyObjectWrapper<>(d.getValue()));
        defended.setCellFactory(col -> new TableCell<>() {
            private final CheckBox checkbox = new CheckBox();
            /**
             * Обновляет ячейку, очищая её при отсутствии данных.
             * @param row данные текущей ячейки
             * @param empty признак пустой ячейки
             */
            @Override protected void updateItem(Row row, boolean empty) {
                super.updateItem(row, empty);
                checkbox.setOnAction(null);
                if (empty || row == null) { setGraphic(null); return; }
                checkbox.setSelected(row.defended);
                checkbox.setOnAction(e -> {
                    row.defended = checkbox.isSelected();
                    row.date = row.defended ? (row.date == null ? LocalDate.now() : row.date) : null;
                    table.refresh();
                    updateActions();
                });
                setGraphic(checkbox);
                setAlignment(Pos.CENTER);
            }
        });
        defended.setPrefWidth(115);
        defended.setSortable(false);
        return defended;
    }

    /**
     * Создаёт столбец дат защиты.
     * @return настроенный столбец таблицы
     */
    private TableColumn<Row, Row> createDateColumn() {
        TableColumn<Row, Row> date = new TableColumn<>("Дата защиты");
        date.setCellValueFactory(d -> new ReadOnlyObjectWrapper<>(d.getValue()));
        date.setCellFactory(col -> new TableCell<>() {
            private final DatePicker picker = new DatePicker();
            /**
             * Обновляет ячейку, очищая её при отсутствии данных.
             * @param row данные текущей ячейки
             * @param empty признак пустой ячейки
             */
            @Override protected void updateItem(Row row, boolean empty) {
                super.updateItem(row, empty);
                // Ячейка может быть переиспользована для другого студента.
                picker.setOnAction(null);
                if (empty || row == null) { setGraphic(null); return; }
                picker.setDisable(!row.defended);
                picker.setValue(row.date);
                picker.setMaxWidth(Double.MAX_VALUE);
                picker.setOnAction(e -> {
                    if (getItem() != row || !row.defended) return;
                    row.date = picker.getValue();
                    updateActions();
                });
                setGraphic(picker);
                setAlignment(Pos.CENTER);
            }
        });
        date.setPrefWidth(210);
        date.setSortable(false);
        return date;
    }

    /**
     * Создаёт панель результатов и кнопки сохранения.
     * @param choice выбранное значение
     * @return настроенный компонент интерфейса
     */
    private VBox createResultsPanel(VBox choice) {
        save.getStyleClass().add("catalog-primary-button");
        cancel.getStyleClass().add("catalog-secondary-button");
        save.setOnAction(e -> saveResults());
        cancel.setOnAction(e -> cancelChanges());
        HBox buttons = new HBox(10, cancel, save);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        message.getStyleClass().add("hint-text");
        message.setWrapText(true);
        VBox panel = new VBox(12, choice, table, message, buttons);
        panel.getStyleClass().add("white-card");
        VBox.setVgrow(table, Priority.ALWAYS);
        return panel;
    }

    /**
     * Заполняет журнал для группы и дисциплины, выбранных на главной странице.
     * @param group выбранная учебная группа
     * @param discipline выбранная дисциплина
     * @throws SQLException при ошибке SQLite
     */
    public void reload(StudyGroup group, Discipline discipline) throws SQLException {
        if (hasChanges() && !resolveUnsavedChanges()) return;
        List<PracticalRepository.Work> works = group == null || discipline == null
                ? List.of() : repository.findWorks(group.id(), discipline.id());
        selecting = true;
        try {
            this.group = group;
            this.discipline = discipline;
            selectedWork = null;
            rows.clear();
            original.clear();
            workChoice.setItems(FXCollections.observableArrayList(works));
            workChoice.setValue(null);
            table.getItems().clear();
        } finally {
            selecting = false;
        }
        if (group == null || discipline == null) {
            message.setText("Сначала выберите группу и дисциплину на главной странице.");
        } else if (works.isEmpty()) {
            message.setText("Работ пока нет. Добавьте их через шестерёнку на главной странице.");
        } else {
            message.setText("Выберите практическую работу из списка.");
        }
        updateActions();
        overview.reload(group, discipline);
    }

    /**
     * Обрабатывает выбор работы с учётом несохранённых результатов текущей работы.
     */
    private void onWorkChosen() {
        if (selecting) return;
        PracticalRepository.Work next = workChoice.getValue();
        if (hasChanges() && !resolveUnsavedChanges()) {
            selecting = true;
            workChoice.setValue(selectedWork);
            selecting = false;
            return;
        }
        try {
            loadWork(next);
        } catch (SQLException error) {
            LOGGER.warn("Не удалось загрузить результаты защит: {}", error.getClass().getSimpleName());
            error("Не удалось загрузить результаты защит", error.getMessage());
            selecting = true;
            workChoice.setValue(selectedWork);
            selecting = false;
        }
    }

    /**
     * Загружает студентов группы и сохранённые даты защит выбранной работы.
     * @param work выбранная практическая работа
     * @throws SQLException при ошибке SQLite
     */
    private void loadWork(PracticalRepository.Work work) throws SQLException {
        List<Student> current = group == null || work == null
                ? List.of() : students.findStudents(group.id(), false);
        current = current.stream().sorted(RussianNameOrder.byName(Student::fullName)).toList();
        Map<Long, LocalDate> stored = work == null ? Map.of() : repository.findDefenses(work.id());
        rows.clear();
        original.clear();
        original.putAll(stored);
        for (Student student : current) rows.add(new Row(student, stored.get(student.id())));
        selectedWork = work;
        table.setItems(FXCollections.observableArrayList(rows));
        message.setText(work == null ? "Выберите работу для просмотра результатов." :
                "Показаны студенты группы. Отметки сохраняются только по кнопке.");
        updateActions();
    }

    /**
     * Собирает непустые даты защит из текущих строк по идентификаторам студентов.
     * @return карта дат защит по идентификаторам студентов
     */
    private Map<Long, LocalDate> draftDefenses() {
        Map<Long, LocalDate> draft = new HashMap<>(original);
        for (Row row : rows) {
            if (row.defended) {
                draft.put(row.student.id(), row.date);
            } else {
                draft.remove(row.student.id());
            }
        }
        return draft;
    }

    /**
     * Проверяет наличие несохранённых изменений по сравнению с сохранённым состоянием.
     * @return true, если имеются несохранённые изменения
     */
    public boolean hasChanges() {
        return selectedWork != null && !original.equals(draftDefenses());
    }

    /**
     * Перед уходом с экрана предлагает сохранить, не сохранять или остаться в журнале.
     * @return true, если можно продолжить переход; false при отказе или ошибке сохранения
     */
    public boolean resolveUnsavedChanges() {
        if (!hasChanges()) return true;
        ButtonType saveChanges = new ButtonType("Сохранить", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Не сохранять", ButtonBar.ButtonData.NO);
        ButtonType stay = new ButtonType("Продолжить редактирование", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert dialog = new Alert(Alert.AlertType.CONFIRMATION,
                "Есть несохранённые результаты защит.", saveChanges, discard, stay);
        dialog.setHeaderText("Сохранить результаты практической работы?");
        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isEmpty() || answer.get() == stay) return false;
        if (answer.get() == saveChanges) return saveResults();
        cancelChanges();
        return true;
    }

    /**
     * Сохраняет результаты защит выбранной работы и обновляет состояние журнала.
     * @return true, если изменения сохранены или отсутствуют; false при невозможности сохранения
     */
    private boolean saveResults() {
        if (!hasChanges()) return true;
        if (group == null || discipline == null || selectedWork == null) return false;
        Map<Long, LocalDate> desired = draftDefenses();
        try {
            repository.saveDefenses(group.id(), discipline.id(), selectedWork.id(), original, desired);
        } catch (SQLException | IllegalArgumentException error) {
            LOGGER.warn("Не удалось сохранить результаты защит: {}", error.getClass().getSimpleName());
            error("Не удалось сохранить результаты", "Изменения не сохранены. " + error.getMessage());
            return false;
        }
        // Транзакция уже завершилась: ошибка повторного чтения не отменяет сохранение.
        original.clear();
        original.putAll(desired);
        updateActions();
        try {
            loadWork(selectedWork);
        } catch (SQLException failure) {
            LOGGER.warn("Результаты сохранены, но не удалось обновить журнал: {}", failure.getClass().getSimpleName());
            error("Не удалось обновить журнал", "Результаты сохранены. " + failure.getMessage());
        }
        message.setText("Результаты защит сохранены.");
        return true;
    }

    /**
     * Отменяет несохранённые результаты защит.
     */
    private void cancelChanges() {
        for (Row row : rows) {
            row.date = original.get(row.student.id());
            row.defended = row.date != null;
        }
        table.refresh();
        message.setText("Несохранённые изменения отменены.");
        updateActions();
    }

    /**
     * Обновляет доступность кнопок в зависимости от выбора и наличия изменений.
     */
    private void updateActions() {
        boolean changed = hasChanges();
        save.setDisable(!changed);
        cancel.setDisable(!changed);
        if (changed) message.setText("Есть несохранённые изменения.");
    }

    /**
     * Показывает диалог с заголовком и подробностями ошибки.
     * @param heading заголовок сообщения
     * @param details подробности сообщения
     */
    private void error(String heading, String details) {
        Alert alert = new Alert(Alert.AlertType.ERROR, details, ButtonType.OK);
        alert.setTitle("EduTrack");
        alert.setHeaderText(heading);
        alert.showAndWait();
    }
}

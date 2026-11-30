package ru.edutrack.ui;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tab;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.geometry.Side;
import javafx.scene.layout.VBox;
import ru.edutrack.db.AttendanceRepository;
import ru.edutrack.db.AttendanceRepository.Lesson;
import ru.edutrack.db.AttendanceRepository.Mark;
import ru.edutrack.db.AttendanceRepository.LessonType;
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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Журнал посещаемости, дата занятия и черновик отметок активных студентов. */
public final class AttendanceJournalPane extends VBox {
    private static final Logger LOGGER = LogManager.getLogger(AttendanceJournalPane.class);
    private final AttendanceRepository repository;
    private final StudentRepository students;
    private final ComboBox<Lesson> lessonChoice = new ComboBox<>();
    private final TableView<StudentRow> table = new TableView<>();
    private final Label message = new Label();
    private final Label counter = new Label();
    private final Button save = new Button("Сохранить изменения");
    private final Button cancel = new Button("Отмена");
    private final Button removeLesson = new Button("Удалить занятие");
    private final List<StudentRow> rows = new ArrayList<>();
    private final Map<Long, Mark> original = new HashMap<>();
    private final AttendanceOverviewPane overview;
    private final AttendancePolicyPane policy;
    private final TabPane tabs = new TabPane();
    private Tab byLessonTab;
    private Tab overviewTab;
    private Tab policyTab;
    private boolean changingTab;
    private StudyGroup group;
    private Discipline discipline;
    private Lesson selectedLesson;
    private boolean selecting;

    private static final class StudentRow {
        private final Student student;
        private Mark mark;
        /**
         * Создаёт строку журнала для студента и его отметки.
         * @param student запись студента
         * @param mark отметка посещаемости
         */
        private StudentRow(Student student, Mark mark) {
            this.student = student;
            this.mark = mark;
        }
    }

    /**
     * Создаёт журнал посещаемости и подключает хранилища занятий и студентов.
     * @param repository хранилище данных
     * @param students хранилище студентов
     */
    public AttendanceJournalPane(AttendanceRepository repository, StudentRepository students) {
        this.repository = Objects.requireNonNull(repository);
        this.students = Objects.requireNonNull(students);
        this.overview = new AttendanceOverviewPane(repository, students);
        this.policy = new AttendancePolicyPane(repository, this::onPolicySaved);
        build();
    }

    /**
     * Собирает элементы журнала в исходном порядке.
     */
    private void build() {
        setSpacing(18);
        getStyleClass().add("statistics-root");
        HBox titleRow = createHeader();
        Label explanation = createExplanation();
        VBox lessonPanel = createLessonPanel();
        configureTable();
        VBox journal = createJournalPanel();
        configureTabs(new VBox(16, lessonPanel, journal));
        getChildren().addAll(titleRow, explanation, tabs);
        updateActions();
    }

    /**
     * Создаёт заголовок с пояснением вкладок.
     * @return настроенный компонент интерфейса
     */
    private HBox createHeader() {
        Label title = new Label("Журнал посещаемости");
        title.getStyleClass().add("card-heading");
        Label titleInfo = new Label("ⓘ");
        titleInfo.getStyleClass().add("catalog-help-icon");
        HelpTooltips.install(titleInfo,
                "«Общий журнал» — показывает всех студентов и все даты занятий в одной таблице.\n" +
                "«По занятию» — позволяет выставлять и изменять отметки для выбранного занятия.\n" +
                "«Учёт в статистике» — определяет, какие занятия влияют на процент " +
                "посещаемости группы и отдельных студентов.",
                420, 300, true);
        HBox titleRow = new HBox(8, title, titleInfo);
        titleRow.setAlignment(Pos.CENTER_LEFT);
        return titleRow;
    }

    /**
     * Создаёт инструкцию для преподавателя.
     * @return настроенный компонент интерфейса
     */
    private Label createExplanation() {
        Label explanation = new Label("Нажмите «Добавить занятие», выберите дату, затем " +
                "выставьте отметки студентам. Изменения записываются в SQLite только после сохранения.");
        explanation.getStyleClass().add("hint-text");
        explanation.setWrapText(true);
        return explanation;
    }

    /**
     * Настраивает выбор, добавление и удаление занятия.
     * @return настроенный компонент интерфейса
     */
    private VBox createLessonPanel() {
        Label dateTitle = new Label("Дата занятия");
        dateTitle.getStyleClass().add("field-label");
        lessonChoice.setPromptText("Выберите занятие");
        lessonChoice.setMaxWidth(Double.MAX_VALUE);
        lessonChoice.setOnAction(event -> selectLesson());
        HBox.setHgrow(lessonChoice, Priority.ALWAYS);
        Button addLesson = new Button("+ Добавить занятие");
        addLesson.getStyleClass().add("catalog-primary-button");
        addLesson.setOnAction(event -> createLesson());
        removeLesson.getStyleClass().add("catalog-danger-button");
        removeLesson.setOnAction(event -> deleteLesson());
        HBox lessonRow = new HBox(10, lessonChoice, addLesson, removeLesson);
        lessonRow.setAlignment(Pos.CENTER_LEFT);
        VBox lessonPanel = new VBox(10, dateTitle, lessonRow);
        lessonPanel.getStyleClass().add("white-card");
        return lessonPanel;
    }

    /**
     * Настраивает состав и размеры столбцов журнала.
     */
    private void configureTable() {
        TableColumn<StudentRow, StudentRow> number = TableColumns.rowNumber();
        number.setMinWidth(50);
        number.setPrefWidth(55);
        number.setMaxWidth(65);
        number.setSortable(false);
        number.setResizable(false);

        TableColumn<StudentRow, String> fullName = new TableColumn<>("ФИО студента");
        fullName.setCellValueFactory(data -> new ReadOnlyStringWrapper(data.getValue().student.fullName()));
        fullName.setPrefWidth(460);
        fullName.setSortable(false);

        TableColumn<StudentRow, StudentRow> markColumn = createMarkColumn();
        table.getColumns().setAll(List.of(number, fullName, markColumn));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getStyleClass().add("attendance-table");
        table.setPlaceholder(new Label("Выберите занятие, чтобы увидеть список студентов."));
        table.setPrefHeight(350);
    }

    /**
     * Создаёт столбец цветных отметок.
     * @return настроенный столбец таблицы
     */
    private TableColumn<StudentRow, StudentRow> createMarkColumn() {
        TableColumn<StudentRow, StudentRow> markColumn = new TableColumn<>("Отметка");
        markColumn.setCellValueFactory(data -> new ReadOnlyObjectWrapper<>(data.getValue()));

        markColumn.setText(null);
        markColumn.setGraphic(createMarkHeader());
        markColumn.setCellFactory(column -> new TableCell<>() {
            private final Button markButton = new Button();
            private final ContextMenu choices = new ContextMenu();
            {
                markButton.getStyleClass().add("attendance-mark-button");
                markButton.setFocusTraversable(false);
                markButton.setTooltip(new Tooltip("Нажмите, чтобы выбрать отметку"));
                markButton.setOnAction(event -> {
                    if (getItem() != null) choices.show(markButton, Side.BOTTOM, 0, 3);
                });
                for (Mark option : new Mark[]{Mark.UNMARKED, Mark.PRESENT, Mark.ABSENT,
                        Mark.EXCUSED, Mark.SICK}) {
                    Label symbol = new Label(visibleSymbol(option));
                    symbol.getStyleClass().addAll("attendance-mark-chip", markColorClass(option));
                    Label description = new Label(markDescription(option));
                    description.getStyleClass().add("attendance-mark-description");
                    HBox optionView = new HBox(12, symbol, description);
                    optionView.setAlignment(Pos.CENTER_LEFT);
                    MenuItem item = new MenuItem();
                    item.setGraphic(optionView);
                    item.setOnAction(event -> {
                        StudentRow current = getItem();
                        if (current == null) return;
                        current.mark = option;
                        applyMarkAppearance(markButton, option);
                        updateActions();
                    });
                    choices.getItems().add(item);
                }
            }
            /**
             * Обновляет ячейку, очищая её при отсутствии данных.
             * @param row данные текущей ячейки
             * @param empty признак пустой ячейки
             */
            @Override protected void updateItem(StudentRow row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) {
                    choices.hide();
                    setGraphic(null);
                    return;
                }
                applyMarkAppearance(markButton, row.mark);
                setGraphic(markButton);
                setAlignment(Pos.CENTER);
            }
        });
        markColumn.setMinWidth(110);
        markColumn.setPrefWidth(150);
        markColumn.setSortable(false);
        return markColumn;
    }

    /**
     * Создаёт заголовок отметки с расшифровкой символов.
     * @return настроенный компонент интерфейса
     */
    private HBox createMarkHeader() {
        // ⓘ объясняет и обозначения, и необходимость нажать на пустую отметку.
        Label markTitle = new Label("Отметка");
        Label markHelp = new Label("ⓘ");
        markHelp.getStyleClass().add("catalog-help-icon");
        HelpTooltips.install(markHelp, "Нажмите на цветную отметку в строке студента, чтобы изменить её.\n" +
                "Пустой серый квадрат — отметка ещё не выставлена (по умолчанию)\n" +
                "+  Присутствовал\n" +
                "-  Отсутствовал без уважительной причины\n" +
                "У  Отсутствовал по уважительной причине\n" +
                "Б  Отсутствовал по болезни\n\n" +
                "После выбора нажмите «Сохранить изменения».",
                400, 250, true);
        HBox markHeader = new HBox(7, markTitle, markHelp);
        markHeader.setAlignment(Pos.CENTER);
        return markHeader;
    }

    /**
     * Создаёт таблицу с подсказкой и кнопками сохранения.
     * @return настроенный компонент интерфейса
     */
    private VBox createJournalPanel() {
        // Цветная компактная легенда остаётся видимой без открытия подсказки.
        Label legend = new Label("Нажмите на отметку, чтобы выбрать статус. Значения обозначений — в ⓘ рядом с заголовком.");
        legend.getStyleClass().add("hint-text");
        legend.setWrapText(true);
        counter.getStyleClass().add("hint-text");
        counter.setWrapText(true);
        message.getStyleClass().add("hint-text");
        message.setWrapText(true);

        save.getStyleClass().add("catalog-primary-button");
        cancel.getStyleClass().add("catalog-secondary-button");
        save.setOnAction(event -> saveMarks());
        cancel.setOnAction(event -> discardDraft());
        HBox actions = new HBox(10, cancel, save);
        actions.setAlignment(Pos.CENTER_RIGHT);

        VBox journal = new VBox(12, legend, table, counter, message, actions);
        journal.getStyleClass().add("white-card");
        VBox.setVgrow(table, Priority.ALWAYS);
        VBox.setVgrow(journal, Priority.ALWAYS);
        return journal;
    }

    /**
     * Подключает вкладки и проверку несохранённых изменений.
     * @param byLesson отметки, сгруппированные по занятиям
     */
    private void configureTabs(VBox byLesson) {
        byLessonTab = new Tab("По занятию", byLesson);
        overviewTab = new Tab("Общий журнал", overview);
        policyTab = new Tab("Учёт в статистике", policy);
        tabs.getTabs().setAll(overviewTab, byLessonTab, policyTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getStyleClass().add("attendance-main-tabs");
        tabs.getSelectionModel().selectedItemProperty().addListener((observable, previous, next) -> {
            if (changingTab || previous == next) return;
            boolean mayLeave = previous == byLessonTab ? resolveSingleChanges()
                    : previous == policyTab ? policy.resolveUnsavedChanges() : true;
            if (!mayLeave) {
                changingTab = true;
                tabs.getSelectionModel().select(previous);
                changingTab = false;
                return;
            }
            if (next == overviewTab && group != null && discipline != null) {
                try { overview.reload(group, discipline); }
                catch (SQLException error) {
                    LOGGER.warn("Не удалось обновить общий журнал: {}", error.getClass().getSimpleName());
                    error("Не удалось обновить общий журнал", error.getMessage());
                }
            }
        });
        VBox.setVgrow(tabs, Priority.ALWAYS);
    }

    /**
     * Буквы на цветных значках отображаются единообразно, независимо от кодов SQLite.
     * @param mark отметка посещаемости
     * @return символ отметки, отображаемый в журнале
     */
    private static String visibleSymbol(Mark mark) {
        return switch (mark) {
            case UNMARKED -> "";
            case PRESENT -> "+";
            case ABSENT -> "-";
            case EXCUSED -> "У";
            case SICK -> "Б";
        };
    }

    /**
     * Определяет CSS-класс цвета для отметки посещаемости.
     * @param mark отметка посещаемости
     * @return имя CSS-класса отметки
     */
    private static String markColorClass(Mark mark) {
        return "attendance-mark-" + mark.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Возвращает пояснение для отображаемой отметки посещаемости.
     * @param mark отметка посещаемости
     * @return текст пояснения к отметке
     */
    private static String markDescription(Mark mark) {
        return switch (mark) {
            case UNMARKED -> "Отметка ещё не выставлена";
            case PRESENT -> "Присутствовал";
            case ABSENT -> "Отсутствовал без уважительной причины";
            case EXCUSED -> "Отсутствовал по уважительной причине";
            case SICK -> "Отсутствовал по болезни";
        };
    }

    /**
     * Обновляет цвет и символ кнопки, не изменяя уже сохранённые данные.
     * @param button кнопка интерфейса
     * @param mark отметка посещаемости
     */
    private static void applyMarkAppearance(Button button, Mark mark) {
        button.setText(visibleSymbol(mark));
        button.getStyleClass().removeAll("attendance-mark-unmarked", "attendance-mark-present",
                "attendance-mark-absent", "attendance-mark-excused", "attendance-mark-sick");
        button.getStyleClass().add(markColorClass(mark));
        button.setAccessibleText(markDescription(mark));
    }

    /**
     * Читает занятия выбранной группы/дисциплины при входе в журнал.
     * @param group выбранная учебная группа
     * @param discipline выбранная дисциплина
     * @throws SQLException при ошибке SQLite
     */
    public void reload(StudyGroup group, Discipline discipline) throws SQLException {
        if (hasChanges() && !resolveUnsavedChanges()) return;
        List<Lesson> lessons = group == null || discipline == null
                ? List.of() : repository.findLessons(group.id(), discipline.id());
        this.group = group;
        this.discipline = discipline;
        selecting = true;
        try {
            lessonChoice.setItems(FXCollections.observableArrayList(lessons));
            lessonChoice.setValue(null);
            selectedLesson = null;
            rows.clear();
            original.clear();
            table.getItems().clear();
            message.setText(group == null || discipline == null
                    ? "Сначала выберите группу и дисциплину на главной странице."
                    : lessons.isEmpty()
                    ? "Занятий пока нет. Нажмите «Добавить занятие»."
                    : "Выберите дату занятия из списка.");
            updateActions();
        } finally {
            selecting = false;
        }
        overview.reload(group, discipline);
        policy.reload(group, discipline);
    }

    /**
     * Переключение даты защищено от потери несохранённых отметок.
     */
    private void selectLesson() {
        if (selecting) return;
        Lesson next = lessonChoice.getValue();
        if (hasChanges() && !resolveUnsavedChanges()) {
            selecting = true;
            lessonChoice.setValue(selectedLesson);
            selecting = false;
            return;
        }
        try {
            loadLesson(next);
        } catch (SQLException error) {
            LOGGER.warn("Не удалось загрузить занятие: {}", error.getClass().getSimpleName());
            error("Не удалось загрузить занятие", error.getMessage());
            selecting = true;
            lessonChoice.setValue(selectedLesson);
            selecting = false;
        }
    }

    /**
     * Загружает только активных студентов, сохраняя исторические отметки архивных.
     * @param lesson занятие
     * @throws SQLException при ошибке SQLite
     */
    private void loadLesson(Lesson lesson) throws SQLException {
        List<Student> active = group == null || lesson == null
                ? List.of() : students.findStudents(group.id(), false);
        active = active.stream().sorted(RussianNameOrder.byName(Student::fullName)).toList();
        Map<Long, Mark> stored = lesson == null ? Map.of() : repository.findMarks(lesson.id());
        rows.clear();
        original.clear();
        original.putAll(stored);
        for (Student student : active) {
            rows.add(new StudentRow(student, stored.getOrDefault(student.id(), Mark.UNMARKED)));
        }
        selectedLesson = lesson;
        table.setItems(FXCollections.observableArrayList(rows));
        message.setText(lesson == null ? "Выберите дату занятия." : rows.isEmpty()
                ? "В группе пока нет студентов. Добавьте их через шестерёнку на главной странице."
                : "Показаны студенты выбранной группы.");
        updateActions();
    }

    /**
     * Объединяет уже сохранённые архивные отметки с текущими активными.
     * @return карта данных, сформированная описанной операцией
     */
    private Map<Long, Mark> draftMarks() {
        Map<Long, Mark> draft = new HashMap<>(original);
        for (StudentRow row : rows) {
            if (row.mark == Mark.UNMARKED) draft.remove(row.student.id());
            else draft.put(row.student.id(), row.mark);
        }
        return draft;
    }

    /**
     * Сравнивает черновик отметок выбранного занятия с сохранённым состоянием.
     * @return true, если изменены отметки выбранного занятия
     */
    private boolean hasSingleChanges() {
        return selectedLesson != null && !original.equals(draftMarks());
    }

    /**
     * Проверяет наличие несохранённых изменений по сравнению с сохранённым состоянием.
     * @return true, если имеются несохранённые изменения
     */
    public boolean hasChanges() {
        return hasSingleChanges() || policy.hasChanges();
    }

    /**
     * Проверяет несохранённые изменения и разрешает переход только после их сохранения или явной отмены.
     * @return true, если можно продолжить переход; false при отказе или ошибке сохранения
     */
    public boolean resolveUnsavedChanges() {
        return resolveSingleChanges() && policy.resolveUnsavedChanges();
    }

    /**
     * Подтверждает сохранение, отмену или продолжение редактирования перед уходом.
     * @return true, если можно покинуть текущий черновик
     */
    private boolean resolveSingleChanges() {
        if (!hasSingleChanges()) return true;
        ButtonType saveChanges = new ButtonType("Сохранить", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Не сохранять", ButtonBar.ButtonData.NO);
        ButtonType stay = new ButtonType("Продолжить редактирование", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert prompt = new Alert(Alert.AlertType.CONFIRMATION,
                "Есть несохранённые отметки посещаемости.", saveChanges, discard, stay);
        prompt.setTitle("EduTrack — Посещаемость");
        prompt.setHeaderText("Сохранить отметки занятия?");
        Optional<ButtonType> answer = prompt.showAndWait();
        if (answer.isEmpty() || answer.get() == stay) return false;
        if (answer.get() == saveChanges) return saveMarks();
        discardDraft();
        return true;
    }

    /**
     * Выбранные параметры создаваемого занятия.
     * @param date дата занятия
     * @param type тип занятия
     */
    private record NewLesson(LocalDate date, LessonType type) {}

    /**
     * Обновляет список занятий после сохранения их типов и участия в статистике.
     */
    private void onPolicySaved() {
        if (group == null || discipline == null) return;
        try {
            Long selectedId = selectedLesson == null ? null : selectedLesson.id();
            List<Lesson> lessons = repository.findLessons(group.id(), discipline.id());
            selecting = true;
            lessonChoice.setItems(FXCollections.observableArrayList(lessons));
            Lesson current = lessons.stream().filter(l -> selectedId != null && l.id() == selectedId)
                    .findFirst().orElse(null);
            lessonChoice.setValue(current);
            selectedLesson = current;
            selecting = false;
            overview.reload(group, discipline);
        } catch (SQLException failure) {
            LOGGER.warn("Не удалось обновить журнал: {}", failure.getClass().getSimpleName());
            error("Не удалось обновить журнал", failure.getMessage());
        } finally { selecting = false; }
    }

    /**
     * Открывает выбор даты и добавляет занятие для текущей группы и дисциплины.
     */
    private void createLesson() {
        if (group == null || discipline == null) {
            error("Группа не выбрана", "Сначала выберите группу и дисциплину на главной странице.");
            return;
        }
        if (hasChanges() && !resolveUnsavedChanges()) return;
        Dialog<NewLesson> dialog = new Dialog<>();
        dialog.setTitle("EduTrack — Новое занятие");
        dialog.setHeaderText("Выберите дату нового занятия");
        DatePicker datePicker = new DatePicker(LocalDate.now());
        datePicker.setEditable(false);
        ComboBox<LessonType> typeChoice = new ComboBox<>(FXCollections.observableArrayList(LessonType.values()));
        typeChoice.setValue(LessonType.LECTURE);
        VBox content = new VBox(10, new Label("Дата занятия:"), datePicker,
                new Label("Тип занятия:"), typeChoice);
        content.setPadding(new Insets(12));
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.setResultConverter(button -> button == ButtonType.OK && datePicker.getValue() != null
                ? new NewLesson(datePicker.getValue(), typeChoice.getValue()) : null);
        Optional<NewLesson> createdInput = dialog.showAndWait();
        if (createdInput.isEmpty()) return;
        try {
            Lesson created = repository.addLesson(group.id(), discipline.id(),
                    createdInput.get().date(), createdInput.get().type());
            List<Lesson> all = repository.findLessons(group.id(), discipline.id());
            selecting = true;
            lessonChoice.setItems(FXCollections.observableArrayList(all));
            lessonChoice.setValue(created);
            selecting = false;
            loadLesson(created);
            message.setText("Занятие добавлено. Теперь выставьте отметки и нажмите «Сохранить изменения».");
            overview.reload(group, discipline);
            policy.reload(group, discipline);
        } catch (SQLException | IllegalArgumentException error) {
            LOGGER.warn("Не удалось добавить занятие: {}", error.getClass().getSimpleName());
            error("Не удалось добавить занятие", error.getMessage());
        }
    }

    /**
     * Запрашивает подтверждение удаления выбранного занятия и обновляет журнал.
     */
    private void deleteLesson() {
        if (selectedLesson == null || group == null || discipline == null) return;
        if (hasChanges() && !resolveUnsavedChanges()) return;
        ButtonType confirm = new ButtonType("Удалить занятие", ButtonBar.ButtonData.OK_DONE);
        Alert dialog = new Alert(Alert.AlertType.WARNING,
                "Удалить занятие " + selectedLesson + " и все отметки за эту дату? " +
                "Перед удалением программа создаст резервную копию базы данных.", confirm, ButtonType.CANCEL);
        dialog.setTitle("EduTrack — Подтверждение удаления");
        dialog.setHeaderText("Удаление занятия");
        if (dialog.showAndWait().filter(confirm::equals).isEmpty()) return;
        try {
            String backup = repository.deleteLesson(group.id(), discipline.id(), selectedLesson.id());
            reload(group, discipline);
            message.setText("Занятие удалено. Резервная копия: " + backup);
        } catch (SQLException error) {
            LOGGER.warn("Не удалось удалить занятие: {}", error.getClass().getSimpleName());
            error("Не удалось удалить занятие", error.getMessage());
        }
    }

    /**
     * Сохраняет черновик отметок текущего занятия и обновляет состояние журнала.
     * @return true, если изменения сохранены или отсутствуют; false при невозможности сохранения
     */
    private boolean saveMarks() {
        if (!hasSingleChanges()) return true;
        if (group == null || discipline == null || selectedLesson == null) return false;
        Map<Long, Mark> desired = draftMarks();
        try {
            repository.saveMarks(group.id(), discipline.id(), selectedLesson.id(), original, desired);
        } catch (SQLException | IllegalArgumentException error) {
            LOGGER.warn("Не удалось сохранить посещаемость: {}", error.getClass().getSimpleName());
            error("Не удалось сохранить посещаемость", "Изменения не сохранены. " + error.getMessage());
            return false;
        }
        original.clear();
        original.putAll(desired);
        updateActions();
        try {
            loadLesson(selectedLesson);
            overview.reload(group, discipline);
        } catch (SQLException failure) {
            LOGGER.warn("Отметки сохранены, но не удалось обновить журнал: {}", failure.getClass().getSimpleName());
            error("Не удалось обновить журнал", "Отметки сохранены. " + failure.getMessage());
        }
        message.setText("Отметки посещаемости сохранены.");
        return true;
    }

    /**
     * Отменяет несохранённые изменения и восстанавливает сохранённые значения.
     */
    private void discardDraft() {
        for (StudentRow row : rows) row.mark = original.getOrDefault(row.student.id(), Mark.UNMARKED);
        table.refresh();
        message.setText("Несохранённые изменения отменены.");
        updateActions();
    }

    /**
     * Обновляет доступность кнопок в зависимости от выбора и наличия изменений.
     */
    private void updateActions() {
        boolean dirty = hasSingleChanges();
        save.setDisable(!dirty);
        cancel.setDisable(!dirty);
        removeLesson.setDisable(selectedLesson == null);
        if (dirty) message.setText("Есть несохранённые изменения.");
        int present = 0, absent = 0, excused = 0, sick = 0, unmarked = 0;
        for (StudentRow row : rows) {
            switch (row.mark) {
                case PRESENT -> present++;
                case ABSENT -> absent++;
                case EXCUSED -> excused++;
                case SICK -> sick++;
                case UNMARKED -> unmarked++;
            }
        }
        counter.setText(rows.isEmpty() ? "" : "Присутствовали: " + present + "   Без причины: " + absent +
                "   Уваж.: " + excused + "   Болезнь: " + sick + "   Не отмечено: " + unmarked);
    }

    /**
     * Показывает диалог с заголовком и подробностями ошибки.
     * @param title заголовок или название
     * @param details подробности сообщения
     */
    private void error(String title, String details) {
        Alert alert = new Alert(Alert.AlertType.ERROR, details, ButtonType.OK);
        alert.setTitle("EduTrack");
        alert.setHeaderText(title);
        alert.showAndWait();
    }
}

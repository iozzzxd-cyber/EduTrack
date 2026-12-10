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
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import ru.edutrack.db.StudentRepository;
import ru.edutrack.db.StudentRepository.RosterEntry;
import ru.edutrack.importer.StudentCsvParser;
import ru.edutrack.model.Student;
import ru.edutrack.service.RussianNameOrder;
import ru.edutrack.model.StudyGroup;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Централизованное управление студентами: черновик ручных правок и импорт CSV. */
public final class StudentManagementPane extends VBox {
    private static final Logger LOGGER = LogManager.getLogger(StudentManagementPane.class);
    private final StudentRepository repository;
    private final Runnable onChanged;
    private final StudentImportPane importPane;
    private final ComboBox<StudyGroup> groupChoice = new ComboBox<>();
    private final TextField newName = new TextField();
    private final TableView<RosterEntry> studentTable = new TableView<>();
    private final Button saveButton = new Button("Сохранить изменения");
    private final Button cancelButton = new Button("Отмена");
    private final Label message = new Label();
    private final Tab listTab = new Tab("Список студентов");
    private final Tab importTab = new Tab("Импорт студентов");
    private final TabPane tabs = new TabPane();
    private final HBox actions = new HBox(10);
    private List<RosterEntry> saved = new ArrayList<>();
    private List<RosterEntry> draft = new ArrayList<>();
    private boolean changingGroup;
    private boolean changingTab;
    private Window owner;

    /**
     * Создаёт компонент интерфейса и подключает необходимые хранилища.
     * @param repository хранилище студентов
     * @param onChanged обновление основной статистики
     */
    public StudentManagementPane(StudentRepository repository, Runnable onChanged) {
        this.repository = repository;
        this.onChanged = onChanged;
        importPane = new StudentImportPane(repository);
        importPane.useExternalGroupChoice();
        importPane.setOnImported(() -> {
            reloadStudents();
            onChanged.run();
        });
        buildContent();
    }

    /**
     * Устанавливает родительское окно для подтверждений.
     * @param owner родительское окно
     */
    public void setOwner(Window owner) {
        this.owner = owner;
        importPane.setOwner(owner);
    }

    /**
     * Показывает группы из справочника, не выбирая первую автоматически.
     * @param groups список учебных групп
     * @throws SQLException при ошибке SQLite
     */
    public void loadGroups(List<StudyGroup> groups) throws SQLException {
        changingGroup = true;
        try {
            groupChoice.setItems(FXCollections.observableArrayList(groups));
            groupChoice.setValue(null);
        } finally {
            changingGroup = false;
        }
        importPane.loadGroups(groups, null);
        saved = new ArrayList<>();
        draft = new ArrayList<>();
        tabs.getSelectionModel().select(listTab);
        newName.clear();
        message.setText("Выберите учебную группу.");
        refreshTable();
    }

    /**
     * Проверяет наличие несохранённых изменений по сравнению с сохранённым состоянием.
     * @return true, если ручные изменения ещё не записаны в SQLite
     */
    public boolean hasChanges() {
        return !saved.equals(draft);
    }

    /**
     * Предлагает сохранить, отменить или продолжить редактирование.
     * @return true, если можно продолжить переход; false при отказе или ошибке сохранения
     */
    public boolean resolveUnsavedChanges() {
        if (!hasChanges()) return true;
        ButtonType save = new ButtonType("Сохранить", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Не сохранять", ButtonBar.ButtonData.NO);
        ButtonType stay = new ButtonType("Продолжить редактирование", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION,
                "Есть несохранённые изменения списка студентов. Как поступить?", save, discard, stay);
        alert.setTitle("EduTrack — Несохранённые изменения");
        alert.setHeaderText("Сохранить изменения студентов?");
        setAlertOwner(alert);
        Optional<ButtonType> answer = alert.showAndWait();
        if (answer.isEmpty() || answer.get() == stay) return false;
        if (answer.get() == save) return saveDraft();
        cancelDraft();
        return true;
    }

    /**
     * Создаёт две вкладки и общие кнопки сохранения и отмены.
     */
    private void buildContent() {
        setPadding(new Insets(16));
        setSpacing(12);
        HBox title = heading("Управление студентами",
                "Выберите группу. Во вкладке «Список студентов» правки сначала " +
                        "остаются черновиком. Чтобы записать их в базу, нажмите «Сохранить изменения». " +
                        "«Отмена» восстанавливает последнее сохранённое состояние.");
        Label groupLabel = new Label("Учебная группа");
        groupLabel.getStyleClass().add("field-label");
        groupChoice.setPromptText("Выберите группу для управления студентами");
        groupChoice.setMaxWidth(Double.MAX_VALUE);
        groupChoice.setOnAction(event -> onGroupChanged());
        VBox groupPanel = new VBox(7, groupLabel, groupChoice);

        listTab.setContent(buildListPane());
        ScrollPane scroll = new ScrollPane(importPane);
        scroll.setFitToWidth(true);
        importTab.setContent(scroll);
        tabs.getTabs().setAll(listTab, importTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getStyleClass().add("management-tabs");
        tabs.setPrefHeight(345);
        tabs.getSelectionModel().selectedItemProperty().addListener((obs, oldTab, nextTab) -> {
            if (changingTab) return;
            if (nextTab == importTab && !resolveUnsavedChanges()) {
                changingTab = true;
                tabs.getSelectionModel().select(oldTab);
                changingTab = false;
            }
            updateActions();
        });

        saveButton.getStyleClass().add("catalog-primary-button");
        saveButton.setOnAction(event -> saveDraft());
        cancelButton.getStyleClass().add("catalog-secondary-button");
        cancelButton.setOnAction(event -> cancelDraft());
        actions.getChildren().addAll(cancelButton, saveButton);
        actions.setAlignment(Pos.CENTER_RIGHT);
        message.getStyleClass().add("hint-text");
        message.setWrapText(true);
        getChildren().addAll(title, groupPanel, tabs, message, actions);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        updateActions();
    }

    /**
     * Форма одного нового студента и таблица состава группы.
     * @return настроенный компонент интерфейса
     */
    private VBox buildListPane() {
        newName.setPromptText("Фамилия Имя Отчество (отчество при наличии)");
        HBox.setHgrow(newName, Priority.ALWAYS);
        Button add = new Button("+ Добавить");
        add.getStyleClass().add("catalog-primary-button");
        add.setOnAction(event -> addStudent());
        HBox input = new HBox(8, newName, add);
        input.setAlignment(Pos.CENTER_LEFT);
        VBox pane = new VBox(12,
                heading("Добавить одного студента",
                        "Введите фамилию и имя (отчество необязательно). Новый студент займёт своё " +
                                "место по алфавиту после сохранения."), input,
                heading("Список студентов",
                        "Меню ⋯ справа позволяет переименовать или " +
                                "пометить на удаление. До сохранения изменения можно отменить."), studentTable);
        pane.setPadding(new Insets(14));
        configureTable(studentTable);
        return pane;
    }

    /**
     * Создаёт таблицу с порядковыми номерами и меню управления строкой.
     * @param table настраиваемая таблица
     */
    private void configureTable(TableView<RosterEntry> table) {
        TableColumn<RosterEntry, RosterEntry> number = TableColumns.rowNumber();
        number.setPrefWidth(54);
        number.setMinWidth(50);
        number.setMaxWidth(65);
        number.setSortable(false);
        number.setResizable(false);

        TableColumn<RosterEntry, String> name = new TableColumn<>("ФИО студента");
        name.setCellValueFactory(data -> new ReadOnlyStringWrapper(data.getValue().fullName()));
        name.setPrefWidth(475);
        name.setSortable(false);

        TableColumn<RosterEntry, RosterEntry> menu = new TableColumn<>("Действия");
        menu.setCellValueFactory(data -> new ReadOnlyObjectWrapper<>(data.getValue()));
        menu.setCellFactory(col -> new TableCell<>() {
            private final MenuButton button = new MenuButton("⋯");
            /**
             * Обновляет ячейку, очищая её при отсутствии данных.
             * @param row данные текущей ячейки
             * @param empty признак пустой ячейки
             */
            @Override protected void updateItem(RosterEntry row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) { setGraphic(null); return; }
                button.getItems().clear();
                MenuItem rename = new MenuItem("Изменить");
                rename.setOnAction(event -> editStudent(row));
                MenuItem delete = new MenuItem("Удалить");
                delete.setOnAction(event -> markDeleted(row));
                button.getItems().addAll(rename, delete);
                setGraphic(button);
                setAlignment(Pos.CENTER);
            }
        });
        menu.setPrefWidth(115);
        menu.setMinWidth(95);
        menu.setSortable(false);
        table.getColumns().setAll(List.of(number, name, menu));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPrefHeight(225);
        table.setPlaceholder(new Label("В выбранной группе нет студентов."));
    }

    /**
     * Создаёт маленький голубой значок информации с Tooltip.
     * @param text отображаемый текст
     * @param hint поясняющий текст
     * @return настроенный компонент интерфейса
     */
    private HBox heading(String text, String hint) {
        Label title = new Label(text);
        title.getStyleClass().add("card-heading");
        Label info = new Label("ⓘ");
        info.getStyleClass().add("catalog-help-icon");
        HelpTooltips.install(info, hint,
                420, 300, false);
        HBox heading = new HBox(8, title, info);
        heading.setAlignment(Pos.CENTER_LEFT);
        return heading;
    }

    /**
     * Смена группы защищена от потери несохранённого черновика.
     */
    private void onGroupChanged() {
        if (changingGroup) return;
        StudyGroup previous = selectedGroup();
        StudyGroup next = groupChoice.getValue();
        if (!resolveUnsavedChanges()) {
            changingGroup = true;
            groupChoice.setValue(previous);
            changingGroup = false;
            return;
        }
        loadGroup(next);
    }

    private StudyGroup loadedGroup;

    /**
     * Возвращает группу текущего черновика.
     * @return группа, для которой загружен текущий черновик
     */
    private StudyGroup selectedGroup() { return loadedGroup; }

    /**
     * Перечитывает выбранную группу и сбрасывает черновик.
     * @param group выбранная учебная группа
     */
    private void loadGroup(StudyGroup group) {
        loadedGroup = group;
        importPane.chooseGroup(group);
        reloadStudents();
    }

    /**
     * Читает список всех студентов группы из базы.
     */
    private void reloadStudents() {
        try {
            saved = new ArrayList<>();
            if (loadedGroup != null) {
                for (Student student : repository.findStudents(loadedGroup.id(), true)) {
                    saved.add(new RosterEntry(student.id(), student.fullName(), student.active()));
                }
            }
            draft = new ArrayList<>(saved);
            newName.clear();
            message.setText(loadedGroup == null ? "Выберите учебную группу." : "Все изменения сохранены.");
            refreshTable();
        } catch (SQLException error) {
            LOGGER.warn("Не удалось загрузить список студентов: {}", error.getClass().getSimpleName());
            showError("Не удалось загрузить список", error.getMessage());
        }
    }

    /**
     * Сортирует по русскому алфавиту и обновляет счётчики вкладок.
     */
    private void refreshTable() {
        Comparator<RosterEntry> alphabetical = RussianNameOrder.byName(RosterEntry::fullName);
        List<RosterEntry> ordered = draft.stream().sorted(alphabetical).toList();
        studentTable.setItems(FXCollections.observableArrayList(ordered));
        listTab.setText("Список студентов (" + ordered.size() + ")");
        updateActions();
    }

    /**
     * Добавляет только в черновик; имя проверяется по правилам CSV.
     */
    private void addStudent() {
        if (loadedGroup == null) { showError("Выберите группу", "Сначала выберите учебную группу."); return; }
        try {
            String name = StudentCsvParser.normalizeName(newName.getText());
            if (containsName(name, null)) throw new IllegalArgumentException("Студент с таким ФИО уже есть в группе.");
            draft.add(new RosterEntry(null, name, true));
            newName.clear();
            message.setText("Студент добавлен в черновик. Нажмите «Сохранить изменения».");
            refreshTable();
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Некорректное ФИО: {}", ex.getClass().getSimpleName());
            showError("Некорректное ФИО", ex.getMessage());
        }
    }

    /**
     * Изменяет ФИО только в текущем черновике.
     * @param row запись текущей строки таблицы
     */
    private void editStudent(RosterEntry row) {
        TextInputDialog prompt = new TextInputDialog(row.fullName());
        prompt.setTitle("Редактирование студента");
        prompt.setHeaderText("Изменить ФИО");
        prompt.setContentText("ФИО студента:");
        if (owner != null) prompt.initOwner(owner);
        prompt.showAndWait().ifPresent(value -> {
            try {
                String name = StudentCsvParser.normalizeName(value);
                if (containsName(name, row)) throw new IllegalArgumentException("Студент с таким ФИО уже есть в группе.");
                replaceRow(row, new RosterEntry(row.id(), name, row.active()));
            } catch (IllegalArgumentException ex) {
                LOGGER.warn("Некорректное ФИО: {}", ex.getClass().getSimpleName());
                showError("Некорректное ФИО", ex.getMessage());
            }
        });
    }

    /**
     * После предупреждения исключает строку из черновика — без SQL до сохранения.
     * @param row запись текущей строки таблицы
     */
    private void markDeleted(RosterEntry row) {
        ButtonType confirm = new ButtonType("Пометить на удаление", ButtonBar.ButtonData.OK_DONE);
        Alert alert = new Alert(Alert.AlertType.WARNING,
                "Студент «" + row.fullName() + "» будет удалён после нажатия «Сохранить изменения». " +
                "До сохранения можно нажать «Отмена». Вместе со студентом будут удалены " +
                "его отметки посещаемости и результаты защит. Перед удалением создаётся резервная копия SQLite.", confirm, ButtonType.CANCEL);
        alert.setTitle("Подтверждение удаления студента");
        alert.setHeaderText("Удалить запись окончательно?");
        setAlertOwner(alert);
        if (alert.showAndWait().filter(confirm::equals).isEmpty()) return;
        draft.remove(row);
        message.setText("Удаление запланировано, но ещё не сохранено.");
        refreshTable();
    }

    /**
     * Заменяет одну запись без изменения её идентификатора.
     * @param old предыдущее значение
     * @param updated число изменённых записей
     */
    private void replaceRow(RosterEntry old, RosterEntry updated) {
        int index = draft.indexOf(old);
        if (index < 0) return;
        draft.set(index, updated);
        message.setText("Есть несохранённые изменения.");
        refreshTable();
    }

    /**
     * Проверяет дубликаты в списке группы.
     * @param name ФИО студента
     * @param except запись, исключаемая из проверки
     * @return true, если найдено совпадающее имя
     */
    private boolean containsName(String name, RosterEntry except) {
        String key = name.toLowerCase(Locale.ROOT);
        return draft.stream().anyMatch(entry -> entry != except &&
                entry.fullName().toLowerCase(Locale.ROOT).equals(key));
    }

    /**
     * Сохраняет все правки одной SQL-транзакцией или оставляет черновик при ошибке.
     * @return true, если изменения сохранены или отсутствуют; false при невозможности сохранения
     */
    private boolean saveDraft() {
        if (!hasChanges()) return true;
        if (loadedGroup == null) return false;
        try {
            StudentRepository.RosterSaveResult result = repository.saveManualRoster(
                    loadedGroup.id(), saved, draft);
            reloadStudents();
            onChanged.run();
            message.setText("Сохранено. Добавлено: " + result.added() +
                    ", изменено: " + result.updated() + ", удалено: " + result.deleted() + "." +
                    (result.backupPath() == null ? "" : " Резервная копия: " + result.backupPath()));
            return true;
        } catch (SQLException | IllegalArgumentException ex) {
            LOGGER.warn("Не удалось сохранить список студентов: {}", ex.getClass().getSimpleName());
            showError("Не удалось сохранить студентов", "Изменения не применены. " + ex.getMessage());
            return false;
        }
    }

    /**
     * Отменяет весь черновик, возвращая последнее сохранённое состояние.
     */
    private void cancelDraft() {
        draft = new ArrayList<>(saved);
        newName.clear();
        message.setText("Несохранённые изменения отменены.");
        refreshTable();
    }

    /**
     * Управляет видимостью действий, когда выбрана вкладка импорта CSV.
     */
    private void updateActions() {
        boolean editable = tabs.getSelectionModel().getSelectedItem() != importTab;
        actions.setVisible(editable);
        actions.setManaged(editable);
        boolean dirty = hasChanges();
        saveButton.setDisable(!dirty);
        cancelButton.setDisable(!dirty);
        if (editable && dirty) message.setText("Есть несохранённые изменения.");
    }

    /**
     * Привязывает предупреждение к окну настроек.
     * @param alert диалоговое окно
     */
    private void setAlertOwner(Alert alert) {
        if (owner != null) alert.initOwner(owner);
    }

    /**
     * Отображает ошибку ввода или SQLite.
     * @param title заголовок или название
     * @param details подробности сообщения
     */
    private void showError(String title, String details) {
        Alert alert = new Alert(Alert.AlertType.ERROR, details, ButtonType.OK);
        alert.setTitle("EduTrack");
        alert.setHeaderText(title);
        setAlertOwner(alert);
        alert.showAndWait();
    }
}

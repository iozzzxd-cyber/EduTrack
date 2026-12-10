package ru.edutrack.ui;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import ru.edutrack.db.CatalogRepository;
import ru.edutrack.db.StudentRepository;
import ru.edutrack.db.PracticalRepository;
import ru.edutrack.model.Discipline;
import ru.edutrack.model.StudyGroup;

import java.net.URL;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Диалог управления группами, дисциплинами, практическими работами и студентами. */
public final class SettingsDialog {
    private static final Logger LOGGER = LogManager.getLogger(SettingsDialog.class);
    private final CatalogRepository repository;
    private final Runnable onChanged;
    private final StudentManagementPane studentManagementPane;
    private final PracticalSettingsPane practicalSettingsPane;
    private final Dialog<Void> dialog = new Dialog<>();

    private final ComboBox<StudyGroup> groupChoice = new ComboBox<>();
    private final TextField groupName = new TextField();
    private final ComboBox<Discipline> disciplineChoice = new ComboBox<>();
    private final TextField disciplineName = new TextField();

    /** Отдельный выбор группы для назначения дисциплин; не меняет выбор на главной. */
    private final ComboBox<StudyGroup> assignmentGroupChoice = new ComboBox<>();
    private final VBox assignments = new VBox(9);
    private final Label changeMessage = new Label();
    private final Button saveAssignmentsButton = new Button("Сохранить изменения");
    private final Button cancelAssignmentsButton = new Button("Отмена");

    private StudyGroup editingGroup;
    private Set<Long> savedIds = new HashSet<>();
    private Set<Long> draftIds = new HashSet<>();
    private boolean changingSelection;
    private boolean changingTab;

    /**
     * Создаёт компонент интерфейса и подключает необходимые хранилища.
     * @param repository SQL-хранилище справочников и назначений
     * @param onChanged обновление списков на главном экране после сохранения
     * @param students хранилище студентов
     * @param practicals хранилище практических работ
     */
    public SettingsDialog(CatalogRepository repository, StudentRepository students,
                          PracticalRepository practicals, Runnable onChanged) {
        this.repository = repository;
        this.onChanged = onChanged;
        this.studentManagementPane = new StudentManagementPane(students, onChanged);
        this.practicalSettingsPane = new PracticalSettingsPane(repository, practicals, onChanged);
        configureDialog();
    }

    /**
     * Открывает настройки: справочники и назначения не выбираются автоматически.
     * @param owner родительское окно
     * @param currentGroup текущая учебная группа
     */
    public void show(Window owner, StudyGroup currentGroup) {
        dialog.initOwner(owner);
        try {
            // Выбор на главной странице остаётся прежним, но внутри настроек
            // преподаватель начинает с пустых выпадающих списков.
            reloadOptions(null, null, null);
            practicalSettingsPane.setOwner(owner);
            studentManagementPane.setOwner(dialog.getDialogPane().getScene() == null
                    ? owner : dialog.getDialogPane().getScene().getWindow());
            dialog.showAndWait();
        } catch (SQLException exception) {
            LOGGER.warn("Не удалось загрузить настройки: {}", exception.getClass().getSimpleName());
            showError("Не удалось загрузить настройки", exception.getMessage());
        }
    }

    /**
     * Создаёт окно и защиту от потери несохранённых изменений при закрытии.
     */
    private void configureDialog() {
        dialog.setTitle("EduTrack — Управление данными");
        dialog.setHeaderText("Настройки учебного журнала");
        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        Tab catalogTab = new Tab("Группы и дисциплины", buildCatalogPane());
        ScrollPane practicalScroll = new ScrollPane(practicalSettingsPane);
        practicalScroll.setFitToWidth(true);
        practicalScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        Tab practicalTab = new Tab("Практические работы", practicalScroll);
        tabs.getTabs().addAll(catalogTab, practicalTab,
                new Tab("Управление студентами", studentManagementPane));
        tabs.getSelectionModel().selectedItemProperty().addListener((observable, previous, next) -> {
            if (changingTab || previous == null || previous == next) return;
            boolean canLeave = previous == catalogTab
                    ? resolveUnsavedChanges()
                    : previous == practicalTab ? practicalSettingsPane.resolveUnsavedChanges()
                    : previous.getContent() == studentManagementPane
                        ? studentManagementPane.resolveUnsavedChanges() : true;
            if (!canLeave) {
                changingTab = true;
                tabs.getSelectionModel().select(previous);
                changingTab = false;
            }
        });
        tabs.setPrefSize(820, 590);
        dialog.getDialogPane().setContent(tabs);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.setOnCloseRequest(event -> {
            if (!resolveUnsavedChanges() || !practicalSettingsPane.resolveUnsavedChanges()
                    || !studentManagementPane.resolveUnsavedChanges()) event.consume();
        });
        Button close = (Button) dialog.getDialogPane().lookupButton(ButtonType.CLOSE);
        close.addEventFilter(ActionEvent.ACTION, event -> {
            if (!resolveUnsavedChanges() || !practicalSettingsPane.resolveUnsavedChanges()
                    || !studentManagementPane.resolveUnsavedChanges()) event.consume();
        });
        URL css = getClass().getResource("/ru/edutrack/styles/app.css");
        if (css != null) dialog.getDialogPane().getStylesheets().add(css.toExternalForm());
    }

    /**
     * Возвращает прокручиваемую страницу групп, дисциплин и назначений.
     * @return настроенный компонент интерфейса
     */
    private ScrollPane buildCatalogPane() {
        VBox column = new VBox(16, buildGroupPanel(), buildDisciplinePanel(), buildAssignmentPanel());
        column.setPadding(new Insets(18));
        ScrollPane scroll = new ScrollPane(column);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return scroll;
    }

    /**
     * Создаёт панель добавления и переименования учебных групп.
     * @return настроенный компонент интерфейса
     */
    private VBox buildGroupPanel() {
        groupChoice.setMaxWidth(Double.MAX_VALUE);
        groupChoice.setPromptText("Выберите группу");
        groupChoice.setOnAction(event -> {
            // Изменение выбора не заполняет поле ввода автоматически.
            groupName.clear();
        });
        groupName.setPromptText("Название группы, например ИБ-2515");
        Button add = new Button("Добавить группу");
        add.setOnAction(event -> perform(() -> {
            String name = groupName.getText().trim();
            repository.addGroup(name);
            reloadOptions(findGroupIdByName(name), selectedDisciplineId(), assignmentGroupId());
        }));
        Button rename = new Button("Переименовать");
        rename.setOnAction(event -> perform(() -> {
            StudyGroup selected = requireGroup();
            repository.renameGroup(selected.id(), groupName.getText());
            reloadOptions(selected.id(), selectedDisciplineId(), assignmentGroupId());
        }));
        Button delete = new Button("Удалить группу");
        delete.getStyleClass().add("catalog-danger-button");
        delete.setOnAction(event -> deleteSelectedGroup());
        return panel("Учебные группы",
                "Чтобы добавить группу, введите название и нажмите «Добавить группу». " +
                "Чтобы переименовать существующую группу, выберите её из списка, " +
                "введите новое название и нажмите «Переименовать». " +
                "Удаление возможно только для группы без студентов и данных успеваемости.",
                null, groupChoice, groupName, buttons(add, rename, delete));
    }

    /**
     * Создаёт панель общего справочника дисциплин.
     * @return настроенный компонент интерфейса
     */
    private VBox buildDisciplinePanel() {
        disciplineChoice.setMaxWidth(Double.MAX_VALUE);
        disciplineChoice.setPromptText("Выберите дисциплину");
        disciplineChoice.setOnAction(event -> {
            // Для добавления и переименования пользователь вводит название сам.
            disciplineName.clear();
        });
        disciplineName.setPromptText("Название дисциплины");
        Button add = new Button("Добавить дисциплину");
        add.setOnAction(event -> perform(() -> {
            String name = disciplineName.getText().trim();
            repository.addDiscipline(name);
            reloadOptions(selectedGroupId(), findDisciplineIdByName(name), assignmentGroupId());
        }));
        Button rename = new Button("Переименовать");
        rename.setOnAction(event -> perform(() -> {
            Discipline selected = requireDiscipline();
            repository.renameDiscipline(selected.id(), disciplineName.getText());
            reloadOptions(selectedGroupId(), selected.id(), assignmentGroupId());
        }));
        Button delete = new Button("Удалить дисциплину");
        delete.getStyleClass().add("catalog-danger-button");
        delete.setOnAction(event -> deleteSelectedDiscipline());
        return panel("Дисциплины",
                "Чтобы добавить дисциплину, введите название и нажмите «Добавить дисциплину». " +
                "Чтобы переименовать дисциплину, выберите её из списка, введите новое название " +
                "и нажмите «Переименовать». Привязка к группе выполняется в разделе ниже. " +
                "Удаление доступно, если дисциплина не используется в учебных результатах.",
                "Добавленная дисциплина не назначается группам автоматически.",
                disciplineChoice, disciplineName, buttons(add, rename, delete));
    }

    /**
     * Создаёт выбор группы, чекбоксы и кнопки сохранения / отмены.
     * @return настроенный компонент интерфейса
     */
    private VBox buildAssignmentPanel() {
        assignmentGroupChoice.setMaxWidth(Double.MAX_VALUE);
        assignmentGroupChoice.setPromptText("Выберите учебную группу");
        assignmentGroupChoice.setOnAction(event -> onAssignmentGroupChanged());
        Label groupLabel = new Label("Учебная группа");
        groupLabel.getStyleClass().add("field-label");
        saveAssignmentsButton.getStyleClass().add("catalog-primary-button");
        saveAssignmentsButton.setOnAction(event -> saveAssignments());
        cancelAssignmentsButton.getStyleClass().add("catalog-secondary-button");
        cancelAssignmentsButton.setOnAction(event -> cancelAssignments());
        HBox actions = new HBox(10, cancelAssignmentsButton, saveAssignmentsButton);
        actions.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);
        changeMessage.getStyleClass().add("hint-text");
        return panel("Назначение дисциплин группе",
                "Выберите учебную группу, отметьте галочками нужные дисциплины и нажмите " +
                "«Сохранить изменения». Кнопка «Отмена» восстанавливает последнее сохранённое состояние.",
                "Выбирайте дисциплины для каждой группы отдельно.",
                groupLabel, assignmentGroupChoice, assignments, changeMessage, actions);
    }

    /**
     * Перечитывает справочники и восстанавливает выборы по идентификаторам.
     * @param groupId идентификатор учебной группы
     * @param disciplineId идентификатор дисциплины
     * @param assignmentGroupId идентификатор группы в разделе назначений
     * @throws SQLException при ошибке SQLite
     */
    private void reloadOptions(Long groupId, Long disciplineId, Long assignmentGroupId) throws SQLException {
        List<StudyGroup> groups = repository.findGroups();
        List<Discipline> disciplines = repository.findDisciplines();
        changingSelection = true;
        try {
            groupChoice.setItems(FXCollections.observableArrayList(groups));
            disciplineChoice.setItems(FXCollections.observableArrayList(disciplines));
            assignmentGroupChoice.setItems(FXCollections.observableArrayList(groups));
            groupChoice.setValue(findGroup(groups, groupId));
            disciplineChoice.setValue(findDiscipline(disciplines, disciplineId));
            assignmentGroupChoice.setValue(findGroup(groups, assignmentGroupId));
            // После открытия настроек и любой успешной операции поля остаются пустыми.
            groupName.clear();
            disciplineName.clear();
        } finally {
            changingSelection = false;
        }
        loadAssignments(assignmentGroupChoice.getValue(), disciplines);
        studentManagementPane.loadGroups(groups);
        practicalSettingsPane.loadGroups(groups);
    }

    /**
     * Выбирает группу только при явно переданном ID.
     * @param groups список учебных групп
     * @param id идентификатор записи
     * @return выбранная группа или null при отсутствии выбора
     */
    private StudyGroup findGroup(List<StudyGroup> groups, Long id) {
        return groups.stream().filter(g -> id != null && g.id() == id)
                .findFirst().orElse(null);
    }

    /**
     * Выбирает дисциплину только при явно переданном ID.
     * @param disciplines список дисциплин
     * @param id идентификатор записи
     * @return выбранная дисциплина или null при отсутствии выбора
     */
    private Discipline findDiscipline(List<Discipline> disciplines, Long id) {
        return disciplines.stream().filter(d -> id != null && d.id() == id)
                .findFirst().orElse(null);
    }

    /**
     * Переключает группу назначений, предварительно разрешая несохранённые изменения.
     */
    private void onAssignmentGroupChanged() {
        if (changingSelection) return;
        StudyGroup next = assignmentGroupChoice.getValue();
        if (editingGroup != null && next != null && editingGroup.id() == next.id()) return;
        if (hasChanges() && !resolveUnsavedChanges()) {
            changingSelection = true;
            assignmentGroupChoice.setValue(editingGroup);
            changingSelection = false;
            return;
        }
        try {
            loadAssignments(next, repository.findDisciplines());
        } catch (SQLException exception) {
            LOGGER.warn("Не удалось загрузить дисциплины: {}", exception.getClass().getSimpleName());
            showError("Не удалось загрузить дисциплины", exception.getMessage());
            changingSelection = true;
            assignmentGroupChoice.setValue(editingGroup);
            changingSelection = false;
        }
    }

    /**
     * Создаёт чекбоксы на основе сохранённых назначений (без SQL-записи при изменении).
     * @param group выбранная учебная группа
     * @param disciplines список дисциплин
     * @throws SQLException при ошибке SQLite
     */
    private void loadAssignments(StudyGroup group, List<Discipline> disciplines) throws SQLException {
        Set<Long> nextSavedIds = group == null ? new HashSet<>() :
                new HashSet<>(repository.findAssignedDisciplineIds(group.id()));
        editingGroup = group;
        savedIds = nextSavedIds;
        draftIds = new HashSet<>(savedIds);
        assignments.getChildren().clear();
        if (group == null) {
            assignments.getChildren().add(new Label("Выберите группу, чтобы увидеть её дисциплины."));
        } else if (disciplines.isEmpty()) {
            assignments.getChildren().add(new Label("Сначала добавьте дисциплину."));
        } else {
            for (Discipline discipline : disciplines) {
                CheckBox checkBox = new CheckBox(discipline.name());
                checkBox.setSelected(savedIds.contains(discipline.id()));
                checkBox.setUserData(discipline.id());
                checkBox.setOnAction(event -> {
                    if (checkBox.isSelected()) draftIds.add(discipline.id());
                    else draftIds.remove(discipline.id());
                    updateActions();
                });
                assignments.getChildren().add(checkBox);
            }
        }
        updateActions();
    }

    /**
     * Включает кнопки только при наличии несохранённых правок.
     */
    private void updateActions() {
        boolean dirty = hasChanges();
        saveAssignmentsButton.setDisable(!dirty);
        cancelAssignmentsButton.setDisable(!dirty);
        changeMessage.setText(editingGroup == null
                ? "Сначала выберите учебную группу."
                : dirty ? "Есть несохранённые изменения." : "Все изменения сохранены.");
    }

    /**
     * Проверяет наличие несохранённых изменений по сравнению с сохранённым состоянием.
     * @return true, если текущие галочки отличаются от сохранённых назначений
     */
    private boolean hasChanges() {
        return !draftIds.equals(savedIds);
    }

    /**
     * Сохраняет все изменения атомарно; возвращает false при ошибке БД.
     * @return true, если изменения сохранены или отсутствуют; false при невозможности сохранения
     */
    private boolean saveAssignments() {
        if (!hasChanges()) return true;
        if (editingGroup == null) return false;
        try {
            repository.replaceAssignments(editingGroup.id(), Set.copyOf(draftIds));
            savedIds = new HashSet<>(draftIds);
            updateActions();
            onChanged.run();
            changeMessage.setText("Изменения сохранены.");
            return true;
        } catch (SQLException exception) {
            LOGGER.warn("Не удалось сохранить назначения: {}", exception.getClass().getSimpleName());
            showError("Не удалось сохранить назначения",
                    "Изменения не сохранены. Если дисциплина уже используется в журнале " +
                    "или практических работах, снять назначение нельзя.\n\n" + exception.getMessage());
            return false;
        }
    }

    /**
     * Отменяет только несохранённые правки и возвращает сохранённые галочки.
     */
    private void cancelAssignments() {
        draftIds = new HashSet<>(savedIds);
        for (javafx.scene.Node node : assignments.getChildren()) {
            if (node instanceof CheckBox box && box.getUserData() instanceof Long id) {
                box.setSelected(savedIds.contains(id));
            }
        }
        updateActions();
        changeMessage.setText("Несохранённые изменения отменены.");
    }

    /**
     * Предлагает сохранить, не сохранять или вернуться к редактированию.
     * @return true, если можно продолжить переход; false при отказе или ошибке сохранения
     */
    private boolean resolveUnsavedChanges() {
        if (!hasChanges()) return true;
        ButtonType save = new ButtonType("Сохранить", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Не сохранять", ButtonBar.ButtonData.NO);
        ButtonType back = new ButtonType("Продолжить редактирование", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION,
                "Назначения дисциплин изменены, но ещё не сохранены. Что сделать с ними?",
                save, discard, back);
        alert.setTitle("Несохранённые изменения");
        alert.setHeaderText("Сохранить изменения перед выходом?");
        Optional<ButtonType> result = alert.showAndWait();
        if (result.isEmpty() || result.get() == back) return false;
        if (result.get() == save) return saveAssignments();
        cancelAssignments();
        return true;
    }

    /**
     * Удаляет группу с её учебными данными после подтверждения.
     */
    private void deleteSelectedGroup() {
        StudyGroup selected = groupChoice.getValue();
        if (selected == null) {
            showError("Выберите группу", "Сначала выберите группу из списка.");
            return;
        }
        if (!confirmDeletion("Удалить группу «" + selected.name() + "»?",
                "Будут удалены все студенты группы, её занятия, практические работы, " +
                "отметки посещаемости и даты защит. Другие группы и общий справочник дисциплин " +
                "сохранятся. Перед удалением будет создана резервная копия базы данных.")) return;
        perform(() -> {
            repository.deleteGroup(selected.id());
            reloadOptions(null, selectedDisciplineId(), null);
        });
    }

    /**
     * Удаляет дисциплину только после подтверждения и проверки зависимых записей.
     */
    private void deleteSelectedDiscipline() {
        Discipline selected = disciplineChoice.getValue();
        if (selected == null) {
            showError("Выберите дисциплину", "Сначала выберите дисциплину из списка.");
            return;
        }
        if (!confirmDeletion("Удалить дисциплину «" + selected.name() + "»?",
                "Назначения дисциплины группам будут удалены. " +
                "Если по ней есть практические работы или другие зависимые данные, удаление будет заблокировано.")) return;
        perform(() -> {
            repository.deleteDiscipline(selected.id());
            reloadOptions(selectedGroupId(), null, assignmentGroupId());
        });
    }

    /**
     * Запрашивает явное подтверждение потенциально необратимой операции.
     * @param question текст вопроса для подтверждения
     * @param explanation пояснение к действию
     * @return true, если пользователь подтвердил удаление
     */
    private boolean confirmDeletion(String question, String explanation) {
        ButtonType delete = new ButtonType("Удалить", ButtonBar.ButtonData.OK_DONE);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, explanation,
                delete, ButtonType.CANCEL);
        alert.setTitle("Подтверждение удаления");
        alert.setHeaderText(question);
        if (dialog.getDialogPane().getScene() != null) {
            alert.initOwner(dialog.getDialogPane().getScene().getWindow());
        }
        return alert.showAndWait().filter(delete::equals).isPresent();
    }

    /**
     * Выполняет изменение справочника, предварительно проверив черновик назначений.
     * @param action операция для выполнения
     * @return true, если операция выполнена
     */
    private boolean perform(SqlAction action) {
        if (!resolveUnsavedChanges()) return false;
        try {
            action.execute();
            onChanged.run();
            return true;
        } catch (IllegalArgumentException exception) {
            LOGGER.warn("Некорректные данные справочника: {}", exception.getClass().getSimpleName());
            showError("Проверьте введённые данные", exception.getMessage());
        } catch (SQLException exception) {
            LOGGER.warn("Ошибка операции со справочником: {}", exception.getClass().getSimpleName());
            String message = exception.getMessage() != null &&
                    exception.getMessage().toLowerCase().contains("unique constraint")
                    ? "Такое название уже существует."
                    : "Операция не выполнена: " + exception.getMessage();
            showError("Ошибка сохранения", message);
        }
        return false;
    }

    /**
     * Требует выбора группы в общем справочнике.
     * @return выбранная группа или null при отсутствии выбора
     */
    private StudyGroup requireGroup() {
        StudyGroup group = groupChoice.getValue();
        if (group == null) throw new IllegalArgumentException("Сначала выберите группу.");
        return group;
    }

    /**
     * Требует выбора дисциплины в общем справочнике.
     * @return выбранная дисциплина или null при отсутствии выбора
     */
    private Discipline requireDiscipline() {
        Discipline discipline = disciplineChoice.getValue();
        if (discipline == null) throw new IllegalArgumentException("Сначала выберите дисциплину.");
        return discipline;
    }

    /**
     * Определяет выбранную группу справочника.
     * @return ID выбранной в справочнике группы или null
     */
    private Long selectedGroupId() {
        return groupChoice.getValue() == null ? null : groupChoice.getValue().id();
    }

    /**
     * Определяет выбранную группу для назначений.
     * @return ID выбранной в разделе назначений группы или null
     */
    private Long assignmentGroupId() {
        return assignmentGroupChoice.getValue() == null ? null : assignmentGroupChoice.getValue().id();
    }

    /**
     * Определяет выбранную дисциплину справочника.
     * @return ID выбранной в справочнике дисциплины или null
     */
    private Long selectedDisciplineId() {
        return disciplineChoice.getValue() == null ? null : disciplineChoice.getValue().id();
    }

    /**
     * Находит ID добавленной группы по уникальному имени.
     * @param name название справочной записи
     * @return идентификатор записи или null при её отсутствии
     * @throws SQLException при ошибке SQLite
     */
    private Long findGroupIdByName(String name) throws SQLException {
        return repository.findGroups().stream().filter(g -> g.name().equalsIgnoreCase(name))
                .findFirst().map(StudyGroup::id).orElse(null);
    }

    /**
     * Находит ID добавленной дисциплины по уникальному имени.
     * @param name название справочной записи
     * @return идентификатор записи или null при её отсутствии
     * @throws SQLException при ошибке SQLite
     */
    private Long findDisciplineIdByName(String name) throws SQLException {
        return repository.findDisciplines().stream().filter(d -> d.name().equalsIgnoreCase(name))
                .findFirst().map(Discipline::id).orElse(null);
    }

    /**
     * Создаёт панель с голубым значком ⓘ и подсказкой по наведению.
     * @param title заголовок или название
     * @param help текст подсказки
     * @param inlineHelp узел подсказки
     * @param nodes элементы интерфейса
     * @return настроенный компонент интерфейса
     */
    private VBox panel(String title, String help, String inlineHelp, javafx.scene.Node... nodes) {
        VBox content = new VBox(9);
        content.getStyleClass().add("catalog-panel");
        Label heading = new Label(title);
        heading.getStyleClass().add("card-heading");
        Label info = new Label("ⓘ");
        info.getStyleClass().add("catalog-help-icon");
        info.setAccessibleText("Справка: " + help);
        HelpTooltips.install(info, help,
                390, 300, true);
        HBox header = new HBox(8, heading, info);
        header.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        content.getChildren().add(header);
        if (inlineHelp != null) {
            Label hint = new Label(inlineHelp);
            hint.setWrapText(true);
            hint.getStyleClass().add("hint-text");
            content.getChildren().add(hint);
        }
        content.getChildren().addAll(nodes);
        return content;
    }

    /**
     * Располагает основные действия компактно, а удаление выделяет отдельно.
     * @param add кнопка добавления
     * @param rename кнопка переименования
     * @param delete кнопка удаления
     * @return настроенный компонент интерфейса
     */
    private VBox buttons(Button add, Button rename, Button delete) {
        add.getStyleClass().add("catalog-primary-button");
        HBox regular = new HBox(8, add, rename);
        HBox.setHgrow(add, Priority.ALWAYS);
        HBox removal = new HBox(delete);
        removal.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);
        return new VBox(8, regular, removal);
    }

    /**
     * Создаёт вкладку-заготовку следующих этапов.
     * @param title заголовок или название
     * @param description поясняющий текст
     * @return настроенный компонент интерфейса
     */
    private Tab placeholderTab(String title, String description) {
        Label label = new Label(description);
        label.setWrapText(true);
        VBox pane = new VBox(label);
        pane.setPadding(new Insets(22));
        return new Tab(title, pane);
    }

    /**
     * Выводит ошибку пользователю, не закрывая настройки.
     * @param title заголовок или название
     * @param message текст сообщения
     */
    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR, message, ButtonType.OK);
        alert.setTitle(title);
        alert.setHeaderText(title);
        if (dialog.getDialogPane().getScene() != null) {
            alert.initOwner(dialog.getDialogPane().getScene().getWindow());
        }
        alert.showAndWait();
    }

    /** SQL-операция, способная завершиться исключением. */
    @FunctionalInterface
    private interface SqlAction {
        /**
         * Выполняет операцию справочника, которая может завершиться исключением SQL.
         * @throws SQLException при ошибке SQLite
         */
        void execute() throws SQLException;
    }
}

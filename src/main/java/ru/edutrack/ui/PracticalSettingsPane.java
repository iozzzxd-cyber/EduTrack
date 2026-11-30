package ru.edutrack.ui;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.Window;
import ru.edutrack.db.CatalogRepository;
import ru.edutrack.db.PracticalRepository;
import ru.edutrack.db.PracticalRepository.Work;
import ru.edutrack.db.PracticalRepository.WorkDraft;
import ru.edutrack.model.Discipline;
import ru.edutrack.model.StudyGroup;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Редактирование набора практических работ выбранной группы и дисциплины. */
public final class PracticalSettingsPane extends VBox {
    private static final Logger LOGGER = LogManager.getLogger(PracticalSettingsPane.class);
    private final CatalogRepository catalogs;
    private final PracticalRepository repository;
    private final Runnable onChanged;
    private final ComboBox<StudyGroup> groupChoice = new ComboBox<>();
    private final ComboBox<Discipline> disciplineChoice = new ComboBox<>();
    private final TextField titleField = new TextField();
    private final ListView<WorkDraft> list = new ListView<>();
    private final Label message = new Label("Сначала выберите учебную группу и дисциплину.");
    private final Button save = new Button("Сохранить изменения");
    private final Button cancel = new Button("Отмена");
    private final Button selectButton = new Button("Выбрать");
    private final Button copyButton = new Button("Копировать в другую группу");
    private final Button removeSelectedButton = new Button("Удалить выбранные");
    private final Button selectAllButton = new Button("Выбрать все");
    private final Label selectedCount = new Label();
    private final HBox bulkToolbar = new HBox(10);
    private final Set<Integer> selectedIndices = new HashSet<>();
    private boolean bulkMode;
    private List<Work> saved = new ArrayList<>();
    private List<WorkDraft> draft = new ArrayList<>();
    private StudyGroup loadedGroup;
    private Discipline loadedDiscipline;
    private Window owner;
    private boolean changingSelection;

    /**
     * Создаёт панель управления практическими работами с уведомлением об изменениях.
     * @param catalogs хранилище учебных справочников
     * @param repository хранилище данных
     * @param onChanged действие после изменения данных
     */
    public PracticalSettingsPane(CatalogRepository catalogs, PracticalRepository repository,
                                 Runnable onChanged) {
        this.catalogs = Objects.requireNonNull(catalogs);
        this.repository = Objects.requireNonNull(repository);
        this.onChanged = Objects.requireNonNull(onChanged);
        build();
    }

    /**
     * Устанавливает родительское окно для диалогов.
     * @param owner родительское окно
     */
    public void setOwner(Window owner) {
        this.owner = owner;
    }

    /**
     * Обновляет список групп для выбора в настройках практических работ.
     * @param groups список учебных групп
     */
    public void loadGroups(List<StudyGroup> groups) {
        changingSelection = true;
        try {
            groupChoice.setItems(FXCollections.observableArrayList(groups));
            groupChoice.setValue(null);
            disciplineChoice.getItems().clear();
            disciplineChoice.setValue(null);
        } finally { changingSelection = false; }
        loadedGroup = null;
        loadedDiscipline = null;
        saved = new ArrayList<>();
        draft = new ArrayList<>();
        titleField.clear();
        bulkMode = false;
        selectedIndices.clear();
        refresh();
    }

    /**
     * Проверяет наличие несохранённых изменений по сравнению с сохранённым состоянием.
     * @return true, если имеются несохранённые изменения
     */
    public boolean hasChanges() {
        return !draft.equals(saved.stream().map(w -> new WorkDraft(w.id(), w.title())).toList());
    }

    /**
     * Проверяет несохранённые изменения и разрешает переход только после их сохранения или явной отмены.
     * @return true, если можно продолжить переход; false при отказе или ошибке сохранения
     */
    public boolean resolveUnsavedChanges() {
        if (!hasChanges()) return true;
        ButtonType saveAction = new ButtonType("Сохранить", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Не сохранять", ButtonBar.ButtonData.NO);
        ButtonType stay = new ButtonType("Продолжить редактирование", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert prompt = new Alert(Alert.AlertType.CONFIRMATION,
                "В списке практических работ есть несохранённые изменения.", saveAction, discard, stay);
        prompt.setTitle("Несохранённые работы");
        prompt.setHeaderText("Сохранить изменения перед выходом?");
        if (owner != null) prompt.initOwner(owner);
        Optional<ButtonType> answer = prompt.showAndWait();
        if (answer.isEmpty() || answer.get() == stay) return false;
        if (answer.get() == saveAction) return saveDraft();
        cancelDraft();
        return true;
    }

    /**
     * Собирает экран настройки практических работ.
     */
    private void build() {
        setPadding(new Insets(18));
        setSpacing(14);
        HBox head = createHeader();
        VBox selection = createSelection();
        configureWorkList();
        HBox workActions = configureBulkActions();
        HBox buttons = createAddActions();
        HBox actions = createSaveActions();
        getChildren().addAll(head, selection, label("Список практических работ"), list,
                workActions, bulkToolbar, titleField, buttons, message, actions);
        VBox.setVgrow(list, Priority.ALWAYS);
        refresh();
    }

    /**
     * Создаёт заголовок и справку.
     * @return настроенный компонент интерфейса
     */
    private HBox createHeader() {
        Label heading = new Label("Практические работы");
        heading.getStyleClass().add("card-heading");
        Label info = new Label("ⓘ");
        info.getStyleClass().add("catalog-help-icon");
        HelpTooltips.install(info, "Выберите группу и дисциплину. Добавляйте, переименовывайте " +
                "или удаляйте работы, затем нажмите «Сохранить изменения». «Отмена» возвращает " +
                "последний сохранённый список. Работа с уже записанными защитами не удаляется.\n\n" +
                "Чтобы скопировать работы в другую группу, сначала сохраните изменения, " +
                "нажмите «Выбрать», отметьте нужные работы и нажмите «Копировать в другую группу». " +
                "Выберите группу и дисциплину назначения, затем нажмите «Копировать». " +
                "Копируются только названия работ, без дат и результатов защит.",
                390, 300, false);
        HBox head = new HBox(8, heading, info);
        head.setAlignment(Pos.CENTER_LEFT);
        return head;
    }

    /**
     * Настраивает выбор группы и дисциплины.
     * @return настроенный компонент интерфейса
     */
    private VBox createSelection() {
        groupChoice.setPromptText("Выберите группу");
        disciplineChoice.setPromptText("Выберите дисциплину группы");
        groupChoice.setMaxWidth(Double.MAX_VALUE);
        disciplineChoice.setMaxWidth(Double.MAX_VALUE);
        groupChoice.setOnAction(e -> chooseGroup());
        disciplineChoice.setOnAction(e -> chooseDiscipline());
        VBox selection = new VBox(7,
                label("Учебная группа"), groupChoice,
                label("Дисциплина"), disciplineChoice);
        return selection;
    }

    /**
     * Настраивает список работ и меню каждой строки.
     */
    private void configureWorkList() {
        list.setPrefHeight(215);
        list.setCellFactory(view -> new ListCell<>() {
            private final Label titleLabel = new Label();
            private final MenuButton menu = new MenuButton();
            private final CheckBox choose = new CheckBox();
            private final HBox row = new HBox(10, choose, titleLabel, menu);
            {
                titleLabel.setMaxWidth(Double.MAX_VALUE);
                HBox.setHgrow(titleLabel, Priority.ALWAYS);
                row.setAlignment(Pos.CENTER_LEFT);
                Color dotColor = Color.web("#17648C");
                HBox dots = new HBox(4.5,
                        new Circle(3, dotColor),
                        new Circle(3, dotColor),
                        new Circle(3, dotColor));
                dots.setAlignment(Pos.CENTER);
                menu.setGraphic(dots);
                menu.getStyleClass().add("practical-work-menu-button");
                menu.setFocusTraversable(false);
                menu.setAccessibleText("Действия с практической работой");
                MenuItem edit = new MenuItem("Изменить");
                edit.setOnAction(event -> renameWork(getIndex()));
                MenuItem delete = new MenuItem("Удалить");
                delete.setOnAction(event -> deleteWork(getIndex()));
                menu.getItems().addAll(edit, delete);
                choose.setOnAction(event -> {
                    int index = getIndex();
                    if (index < 0 || index >= draft.size()) return;
                    if (choose.isSelected()) selectedIndices.add(index);
                    else selectedIndices.remove(index);
                    refreshBulkActions();
                });
            }
            /**
             * Обновляет ячейку, очищая её при отсутствии данных.
             * @param entry запись списка
             * @param empty признак пустой ячейки
             */
            @Override protected void updateItem(WorkDraft entry, boolean empty) {
                super.updateItem(entry, empty);
                if (empty || entry == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    titleLabel.setText("№" + (getIndex() + 1) + " — " + entry.title());
                    choose.setVisible(bulkMode);
                    choose.setManaged(bulkMode);
                    choose.setSelected(selectedIndices.contains(getIndex()));
                    menu.setVisible(!bulkMode);
                    menu.setManaged(!bulkMode);
                    setText(null);
                    setGraphic(row);
                }
            }
        });
        list.setPlaceholder(new Label("Выберите дисциплину или добавьте первую работу."));
    }

    /**
     * Настраивает массовый выбор, копирование и удаление.
     * @return настроенный компонент интерфейса
     */
    private HBox configureBulkActions() {
        selectButton.getStyleClass().add("catalog-secondary-button");
        selectButton.setOnAction(event -> {
            bulkMode = !bulkMode;
            selectedIndices.clear();
            refresh();
        });
        selectAllButton.getStyleClass().add("catalog-secondary-button");
        selectAllButton.setOnAction(event -> {
            if (selectedIndices.size() == draft.size()) selectedIndices.clear();
            else { selectedIndices.clear(); for (int i = 0; i < draft.size(); i++) selectedIndices.add(i); }
            list.refresh();
            refreshBulkActions();
        });
        copyButton.getStyleClass().add("catalog-primary-button");
        copyButton.setOnAction(event -> copySelectedWorks());
        removeSelectedButton.getStyleClass().add("catalog-danger-button");
        removeSelectedButton.setOnAction(event -> deleteSelectedWorks());
        selectedCount.getStyleClass().add("hint-text");
        bulkToolbar.getChildren().addAll(selectedCount, selectAllButton, copyButton, removeSelectedButton);
        bulkToolbar.setAlignment(Pos.CENTER_LEFT);
        HBox workActions = new HBox(10, selectButton);
        workActions.setAlignment(Pos.CENTER_LEFT);
        return workActions;
    }

    /**
     * Создаёт поле названия и кнопку добавления.
     * @return настроенный компонент интерфейса
     */
    private HBox createAddActions() {
        titleField.setPromptText("Введите название новой практической работы");
        titleField.setMaxWidth(Double.MAX_VALUE);
        Button add = new Button("Добавить работу");
        add.getStyleClass().add("catalog-primary-button");
        add.setOnAction(e -> addWork());
        HBox buttons = new HBox(add);
        buttons.setAlignment(Pos.CENTER_LEFT);
        return buttons;
    }

    /**
     * Настраивает сохранение и отмену черновика.
     * @return настроенный компонент интерфейса
     */
    private HBox createSaveActions() {
        save.getStyleClass().add("catalog-primary-button");
        cancel.getStyleClass().add("catalog-secondary-button");
        save.setOnAction(e -> saveDraft());
        cancel.setOnAction(e -> cancelDraft());
        HBox actions = new HBox(10, cancel, save);
        actions.setAlignment(Pos.CENTER_RIGHT);
        message.getStyleClass().add("hint-text");
        message.setWrapText(true);
        return actions;
    }

    /**
     * Создаёт подпись для поля настроек.
     * @param text отображаемый текст
     * @return настроенный компонент интерфейса
     */
    private Label label(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("field-label");
        return label;
    }

    /**
     * Обрабатывает смену группы с проверкой черновика и обновлением дисциплин.
     */
    private void chooseGroup() {
        if (changingSelection) return;
        if (!resolveUnsavedChanges()) {
            changingSelection = true;
            groupChoice.setValue(loadedGroup);
            changingSelection = false;
            return;
        }
        StudyGroup next = groupChoice.getValue();
        try {
            changingSelection = true;
            disciplineChoice.setItems(FXCollections.observableArrayList(
                    next == null ? List.of() : catalogs.findDisciplinesForGroup(next.id())));
            disciplineChoice.setValue(null);
            loadedGroup = next;
            loadedDiscipline = null;
            saved = new ArrayList<>();
            draft = new ArrayList<>();
            titleField.clear();
            refresh();
        } catch (SQLException exception) {
            LOGGER.warn("Не удалось загрузить дисциплины: {}", exception.getClass().getSimpleName());
            showError("Не удалось загрузить дисциплины", exception.getMessage());
            groupChoice.setValue(loadedGroup);
        } finally { changingSelection = false; }
    }

    /**
     * Обрабатывает смену дисциплины с проверкой черновика.
     */
    private void chooseDiscipline() {
        if (changingSelection) return;
        if (!resolveUnsavedChanges()) {
            changingSelection = true;
            disciplineChoice.setValue(loadedDiscipline);
            changingSelection = false;
            return;
        }
        Discipline next = disciplineChoice.getValue();
        try {
            loadWorks(next);
        } catch (SQLException exception) {
            LOGGER.warn("Не удалось загрузить работы: {}", exception.getClass().getSimpleName());
            showError("Не удалось загрузить работы", exception.getMessage());
            changingSelection = true;
            disciplineChoice.setValue(loadedDiscipline);
            changingSelection = false;
        }
    }

    /**
     * Загружает список работ выбранной дисциплины и формирует черновик.
     * @param next новое выбранное значение
     * @throws SQLException при ошибке SQLite
     */
    private void loadWorks(Discipline next) throws SQLException {
        List<Work> found = loadedGroup == null || next == null ? List.of()
                : repository.findWorks(loadedGroup.id(), next.id());
        loadedDiscipline = next;
        saved = new ArrayList<>(found);
        draft = new ArrayList<>(found.stream().map(w -> new WorkDraft(w.id(), w.title())).toList());
        titleField.clear();
        bulkMode = false;
        selectedIndices.clear();
        refresh();
    }

    /**
     * Проверяет название и добавляет новую работу в черновик.
     */
    private void addWork() {
        if (!hasSelection()) return;
        try {
            String title = PracticalRepository.normalizeTitle(titleField.getText());
            checkDuplicate(title, null);
            draft.add(new WorkDraft(null, title));
            titleField.clear();
            refresh();
        } catch (IllegalArgumentException error) {
            LOGGER.warn("Некорректное название работы: {}", error.getClass().getSimpleName());
            showError("Проверьте название", error.getMessage());
        }
    }

    /**
     * Меняет название выбранной работы в черновике, не изменяя историю защит.
     * @param index индекс записи
     */
    private void renameWork(int index) {
        if (!hasSelection() || index < 0 || index >= draft.size()) return;
        WorkDraft old = draft.get(index);
        TextInputDialog dialog = new TextInputDialog(old.title());
        dialog.setTitle("Редактирование практической работы");
        dialog.setHeaderText("Изменить название работы №" + (index + 1));
        dialog.setContentText("Название:");
        if (owner != null) dialog.initOwner(owner);
        dialog.showAndWait().ifPresent(value -> {
            try {
                String title = PracticalRepository.normalizeTitle(value);
                if (title.equals(old.title())) return;
                checkDuplicate(title, index);
                draft.set(index, new WorkDraft(old.id(), title));
                refresh();
                list.getSelectionModel().select(index);
            } catch (IllegalArgumentException error) {
                LOGGER.warn("Некорректное название работы: {}", error.getClass().getSimpleName());
                showError("Проверьте название", error.getMessage());
            }
        });
    }

    /**
     * Предлагает удалить одну работу из черновика; окончательная проверка — при сохранении.
     * @param index индекс записи
     */
    private void deleteWork(int index) {
        if (!hasSelection() || index < 0 || index >= draft.size()) return;
        WorkDraft target = draft.get(index);
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Исключить «" + target.title() + "» из списка? Изменение вступит в силу только после сохранения. " +
                "Если по работе уже есть защиты, удаление из базы будет запрещено.",
                ButtonType.YES, ButtonType.NO);
        confirm.setHeaderText("Удалить практическую работу?");
        if (owner != null) confirm.initOwner(owner);
        if (confirm.showAndWait().filter(ButtonType.YES::equals).isEmpty()) return;
        draft.remove(index);
        selectedIndices.clear();
        refresh();
    }

    /**
     * Проверяет выбор группы и дисциплины; при отсутствии выбора показывает ошибку.
     * @return true, если выбраны группа и дисциплина
     */
    private boolean hasSelection() {
        if (loadedGroup == null || loadedDiscipline == null) {
            showError("Выберите дисциплину", "Сначала выберите группу и назначенную ей дисциплину.");
            return false;
        }
        return true;
    }

    /**
     * Проверяет отсутствие повторяющегося названия в черновике без учёта регистра.
     * @param name название работы
     * @param ignoreIndex индекс записи, исключаемой из проверки, или null
     */
    private void checkDuplicate(String name, Integer ignoreIndex) {
        for (int i = 0; i < draft.size(); i++) {
            if ((ignoreIndex == null || i != ignoreIndex) && draft.get(i).title().equalsIgnoreCase(name)) {
                throw new IllegalArgumentException("Такая практическая работа уже есть в списке.");
            }
        }
    }

    /**
     * Сохраняет изменения черновика и обновляет представление.
     * @return true, если изменения сохранены или отсутствуют; false при невозможности сохранения
     */
    private boolean saveDraft() {
        if (!hasChanges()) return true;
        if (loadedGroup == null || loadedDiscipline == null) return false;
        try {
            repository.saveWorks(loadedGroup.id(), loadedDiscipline.id(), saved, draft);
            loadWorks(loadedDiscipline);
            message.setText("Список практических работ сохранён.");
            onChanged.run();
            return true;
        } catch (SQLException | IllegalArgumentException failure) {
            LOGGER.warn("Не удалось сохранить работы: {}", failure.getClass().getSimpleName());
            showError("Не удалось сохранить работы", "Изменения не применены. " + failure.getMessage());
            return false;
        }
    }

    /**
     * Восстанавливает сохранённый список работ и отменяет изменения черновика.
     */
    private void cancelDraft() {
        draft = new ArrayList<>(saved.stream().map(w -> new WorkDraft(w.id(), w.title())).toList());
        titleField.clear();
        refresh();
        message.setText("Несохранённые изменения отменены.");
    }

    /**
     * Режим массовых действий не изменяет базу, пока не нажато «Сохранить».
     */
    private void refreshBulkActions() {
        bulkToolbar.setVisible(bulkMode);
        bulkToolbar.setManaged(bulkMode);
        selectedCount.setText("Выбрано: " + selectedIndices.size());
        selectAllButton.setText(selectedIndices.size() == draft.size() ? "Снять все" : "Выбрать все");
        copyButton.setDisable(selectedIndices.isEmpty() || hasChanges());
        removeSelectedButton.setDisable(selectedIndices.isEmpty());
    }

    /**
     * После подтверждения исключает выбранные работы из черновика.
     */
    private void deleteSelectedWorks() {
        if (selectedIndices.isEmpty()) return;
        Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION,
                "Пометить выбранные работы (" + selectedIndices.size() + ") на удаление? " +
                "Удаление из SQLite произойдёт только после «Сохранить изменения». " +
                "Работы с уже записанными защитами удалить нельзя.", ButtonType.YES, ButtonType.NO);
        confirmation.setTitle("Удаление практических работ");
        if (owner != null) confirmation.initOwner(owner);
        if (confirmation.showAndWait().filter(ButtonType.YES::equals).isEmpty()) return;
        selectedIndices.stream().sorted(Comparator.reverseOrder()).forEach(index -> draft.remove((int) index));
        selectedIndices.clear();
        bulkMode = false;
        refresh();
    }

    /**
     * Назначение для копирования работ.
     * @param group группа назначения
     * @param discipline учебная дисциплина
     */
    private record CopyTarget(StudyGroup group, Discipline discipline) {}

    /**
     * Предпросмотр назначения и копирование только сохранённых названий.
     */
    private void copySelectedWorks() {
        if (loadedGroup == null || loadedDiscipline == null || selectedIndices.isEmpty()) return;
        if (hasChanges()) {
            showError("Несохранённые изменения", "Сначала сохраните или отмените изменения в списке работ.");
            return;
        }
        List<Long> ids = selectedIndices.stream().sorted().map(index -> draft.get(index).id()).toList();
        if (ids.stream().anyMatch(Objects::isNull)) {
            showError("Несохранённые работы", "Сначала сохраните новые работы в исходной группе.");
            return;
        }
        try {
            Optional<CopyTarget> answer = chooseCopyTarget(ids);
            if (answer.isEmpty()) return;
            CopyTarget dest = answer.get();
            var result = repository.copyWorks(loadedGroup.id(), loadedDiscipline.id(),
                    dest.group().id(), dest.discipline().id(), ids);
            selectedIndices.clear();
            bulkMode = false;
            refresh();
            message.setText("Скопировано работ: " + result.copied() +
                    ". Уже существовали: " + result.skipped() + ". Результаты защит не переносились.");
            onChanged.run();
        } catch (SQLException | IllegalArgumentException error) {
            LOGGER.warn("Копирование работ не выполнено: {}", error.getClass().getSimpleName());
            showError("Копирование не выполнено", error.getMessage());
        }
    }

    /**
     * Показывает диалог выбора группы и дисциплины для копирования работ.
     * @param ids идентификаторы выбранных работ
     * @return выбранное назначение или пустой результат при отмене
     * @throws SQLException если не удалось загрузить группы
     */
    private Optional<CopyTarget> chooseCopyTarget(List<Long> ids) throws SQLException {
        Dialog<CopyTarget> dialog = new Dialog<>();
        dialog.setTitle("Копирование практических работ");
        dialog.setHeaderText("Выберите группу и дисциплину назначения");
        if (owner != null) dialog.initOwner(owner);
        ComboBox<StudyGroup> targetGroup = new ComboBox<>();
        ComboBox<Discipline> targetDiscipline = new ComboBox<>();
        targetGroup.setItems(FXCollections.observableArrayList(catalogs.findGroups()));
        targetGroup.setPromptText("Группа назначения");
        targetDiscipline.setPromptText("Дисциплина назначения");
        targetGroup.setMaxWidth(Double.MAX_VALUE);
        targetDiscipline.setMaxWidth(Double.MAX_VALUE);
        Label preview = new Label("Выберите группу и дисциплину назначения.");
        preview.getStyleClass().add("hint-text");
        preview.setWrapText(true);
        Runnable updatePreview = () -> updateCopyPreview(
                targetGroup.getValue(), targetDiscipline.getValue(), ids.size(), preview);
        targetGroup.setOnAction(event -> {
            StudyGroup selected = targetGroup.getValue();
            try {
                targetDiscipline.setItems(FXCollections.observableArrayList(
                        selected == null ? List.of() : catalogs.findDisciplinesForGroup(selected.id())));
                targetDiscipline.setValue(null);
            } catch (SQLException error) {
                LOGGER.warn("Ошибка выбора группы: {}", error.getClass().getSimpleName());
                showError("Ошибка выбора группы", error.getMessage());
            }
            updatePreview.run();
        });
        targetDiscipline.setOnAction(event -> updatePreview.run());
        VBox body = new VBox(12,
                label("Учебная группа"), targetGroup,
                label("Дисциплина"), targetDiscipline, preview);
        body.setPadding(new Insets(14));
        dialog.getDialogPane().setContent(body);
        ButtonType copy = new ButtonType("Копировать", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(copy, ButtonType.CANCEL);
        dialog.setResultConverter(button -> button == copy && targetGroup.getValue() != null
                && targetDiscipline.getValue() != null
                ? new CopyTarget(targetGroup.getValue(), targetDiscipline.getValue()) : null);
        return dialog.showAndWait();
    }

    /**
     * Показывает количество новых и уже существующих работ в группе назначения.
     * @param destination группа назначения
     * @param subject дисциплина назначения
     * @param selectedCount количество выбранных работ
     * @param preview текст предварительного просмотра
     */
    private void updateCopyPreview(StudyGroup destination, Discipline subject,
                                   int selectedCount, Label preview) {
        try {
            if (destination == null || subject == null) {
                preview.setText("Выберите группу и дисциплину назначения.");
                return;
            }
            List<Work> existing = repository.findWorks(destination.id(), subject.id());
            Set<String> names = new HashSet<>();
            for (Work work : existing) names.add(work.title().toLowerCase(java.util.Locale.ROOT));
            long duplicates = selectedIndices.stream().filter(index ->
                    names.contains(draft.get(index).title().toLowerCase(java.util.Locale.ROOT))).count();
            preview.setText("Выбрано: " + selectedCount + ". Уже есть в группе назначения: " + duplicates +
                    ". Новых работ: " + (selectedCount - duplicates) + ". Даты и результаты защит не копируются.");
        } catch (SQLException failure) {
            LOGGER.warn("Не удалось загрузить группу назначения: {}", failure.getClass().getSimpleName());
            preview.setText("Не удалось прочитать группу назначения: " + failure.getMessage());
        }
    }

    /**
     * Обновляет список практических работ и доступность действий.
     */
    private void refresh() {
        list.setItems(FXCollections.observableArrayList(draft));
        list.refresh();
        selectButton.setText(bulkMode ? "Отмена выбора" : "Выбрать");
        selectButton.setDisable(loadedDiscipline == null || draft.isEmpty());
        refreshBulkActions();
        save.setDisable(!hasChanges());
        cancel.setDisable(!hasChanges());
        message.setText(loadedDiscipline == null
                ? "Выберите группу и дисциплину для настройки списка практических работ."
                : hasChanges() ? "Есть несохранённые изменения." : "Все изменения сохранены.");
    }

    /**
     * Показывает сообщение об ошибке в настройках.
     * @param title заголовок или название
     * @param detail подробности сообщения
     */
    private void showError(String title, String detail) {
        Alert alert = new Alert(Alert.AlertType.ERROR, detail, ButtonType.OK);
        alert.setTitle("EduTrack");
        alert.setHeaderText(title);
        if (owner != null) alert.initOwner(owner);
        alert.showAndWait();
    }
}

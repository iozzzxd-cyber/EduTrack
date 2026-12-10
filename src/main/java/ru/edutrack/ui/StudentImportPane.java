package ru.edutrack.ui;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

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
import javafx.scene.control.RadioButton;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import ru.edutrack.db.StudentRepository;
import ru.edutrack.importer.StudentCsvParser;
import ru.edutrack.model.Student;
import ru.edutrack.model.StudyGroup;

import java.io.IOException;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Optional;

/** Импорт CSV с тремя явно выбираемыми режимами и предварительным просмотром изменений. */
public final class StudentImportPane extends VBox {
    private static final Logger LOGGER = LogManager.getLogger(StudentImportPane.class);
    private final StudentRepository repository;
    private final StudentCsvParser parser = new StudentCsvParser();
    private final ComboBox<StudyGroup> groupChoice = new ComboBox<>();
    private final Label groupLabel = new Label("Учебная группа");
    private Runnable onImported = () -> {};
    private final Label fileLabel = new Label("CSV-файл не выбран");
    private final Label summary = new Label("Выберите группу, CSV-файл и режим импорта.");
    private final Label modeWarning = new Label();
    private final TableView<PreviewRow> previewTable = new TableView<>();
    private final TextArea problems = new TextArea();
    private final Button importButton = new Button("Импортировать студентов");

    private final ToggleGroup modes = new ToggleGroup();
    private final RadioButton fullReplaceMode = new RadioButton("Полностью заменить список группы");
    private final RadioButton addMode = new RadioButton("Добавить к существующему списку");
    private final RadioButton newListMode = new RadioButton("Добавить новый список");

    private StudentCsvParser.Preview parsed;
    private Window owner;

    /**
     * Создаёт компонент интерфейса и подключает необходимые хранилища.
     * @param repository операции со студентами в SQLite
     */
    public StudentImportPane(StudentRepository repository) {
        this.repository = repository;
        buildContent();
    }

    /**
     * Устанавливает окно, которому принадлежат диалоги выбора файла и подтверждений.
     * @param owner родительское окно
     */
    public void setOwner(Window owner) {
        this.owner = owner;
    }

    /**
     * Обновляет группы; при входе в настройки список начинается без выбора.
     * @param groups список учебных групп
     * @param preferredId идентификатор для восстановления выбора или null
     */
    public void loadGroups(List<StudyGroup> groups, Long preferredId) {
        groupChoice.setItems(FXCollections.observableArrayList(groups));
        groupChoice.setValue(groups.stream()
                .filter(g -> preferredId != null && preferredId == g.id())
                .findFirst().orElse(null));
        modes.selectToggle(null);
        resetPreview();
    }

    /**
     * В режиме встроенной вкладки использует единственный общий выбор группы.
     */
    public void useExternalGroupChoice() {
        groupLabel.setManaged(false);
        groupLabel.setVisible(false);
        groupChoice.setManaged(false);
        groupChoice.setVisible(false);
    }

    /**
     * При смене внешней группы обновляет предварительный просмотр импорта.
     * @param group выбранная учебная группа
     */
    public void chooseGroup(StudyGroup group) {
        groupChoice.setValue(group);
        resetPreview();
    }

    /**
     * Вызывается только после действительно завершённого импорта.
     * @param onImported действие после успешного импорта
     */
    public void setOnImported(Runnable onImported) {
        this.onImported = java.util.Objects.requireNonNull(onImported);
    }

    /**
     * Строит вкладку импорта с пояснениями ⓘ напротив каждого режима.
     */
    private void buildContent() {
        setSpacing(12);
        setPadding(new Insets(18));
        VBox instructions = createInstructions();
        configureGroupChoice();
        HBox fileRow = createFileChoice();
        VBox modeBox = createModeChoice();
        configurePreview();
        HBox actions = createImportActions();
        getChildren().addAll(instructions, groupLabel, groupChoice, fileRow, modeBox,
                modeWarning, previewTable, problems, summary, actions);
    }

    /**
     * Создаёт инструкцию по формату CSV.
     * @return настроенный компонент интерфейса
     */
    private VBox createInstructions() {
        Label formatHint = new Label("Поддерживаются CSV в UTF-8: одна колонка «ФИО» или " +
                "три колонки «Фамилия;Имя;Отчество».");
        formatHint.setWrapText(true);
        formatHint.getStyleClass().add("hint-text");
        VBox instructions = new VBox(6,
                heading("Импорт студентов", "Выберите существующую группу, загрузите CSV-файл, " +
                        "выберите способ импорта и проверьте предварительный просмотр."), formatHint);
        return instructions;
    }

    /**
     * Настраивает выбор группы для импорта.
     */
    private void configureGroupChoice() {
        groupLabel.getStyleClass().add("field-label");
        groupChoice.setMaxWidth(Double.MAX_VALUE);
        groupChoice.setPromptText("Выберите существующую группу");
        groupChoice.setOnAction(event -> resetPreview());
    }

    /**
     * Создаёт выбор CSV-файла.
     * @return настроенный компонент интерфейса
     */
    private HBox createFileChoice() {
        Button choose = new Button("Выбрать CSV-файл");
        choose.getStyleClass().add("catalog-secondary-button");
        choose.setOnAction(event -> pickFile());
        fileLabel.setWrapText(true);
        fileLabel.getStyleClass().add("hint-text");
        HBox fileRow = new HBox(12, choose, fileLabel);
        fileRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(fileLabel, Priority.ALWAYS);
        return fileRow;
    }

    /**
     * Создаёт три режима импорта и их подсказки.
     * @return настроенный компонент интерфейса
     */
    private VBox createModeChoice() {
        Label modeTitle = new Label("Режим импорта");
        modeTitle.getStyleClass().add("field-label");
        fullReplaceMode.setToggleGroup(modes);
        addMode.setToggleGroup(modes);
        newListMode.setToggleGroup(modes);
        // Ни один вариант намеренно не выбран заранее: пользователь определяет последствия сам.
        modes.selectToggle(null);
        modes.selectedToggleProperty().addListener((obs, old, value) -> updatePreview());
        VBox modeBox = new VBox(10, modeTitle,
                modeRow(newListMode,
                        "Создаёт первый список студентов в уже существующей, но пустой группе. " +
                        "Если в группе есть хотя бы один студент, " +
                        "операция будет запрещена. Для исправления ошибочного импорта " +
                        "используйте «Полностью заменить список группы»."),
                modeRow(addMode,
                        "Добавляет в выбранную группу только новых студентов. Уже существующие " +
                        "записи не дублируются."),
                modeRow(fullReplaceMode,
                        "Удаляет все прежние записи студентов выбранной группы " +
                        "и загружает студентов из файла заново. Связанные с удаляемыми студентами " +
                        "результаты успеваемости также будут удалены. Перед заменой создаётся " +
                        "резервная копия базы и запрашивается подтверждение."));
        return modeBox;
    }

    /**
     * Настраивает предварительный просмотр и сообщения.
     */
    private void configurePreview() {
        modeWarning.setWrapText(true);
        modeWarning.getStyleClass().add("hint-text");
        modeWarning.setVisible(false);
        modeWarning.setManaged(false);

        TableColumn<PreviewRow, String> number = new TableColumn<>("Строка");
        number.setCellValueFactory(data -> new ReadOnlyStringWrapper(
                data.getValue().line() == 0 ? "—" : String.valueOf(data.getValue().line())));
        number.setPrefWidth(70);
        TableColumn<PreviewRow, String> fullName = new TableColumn<>("ФИО");
        fullName.setCellValueFactory(data -> new ReadOnlyStringWrapper(data.getValue().name()));
        fullName.setPrefWidth(300);
        TableColumn<PreviewRow, String> status = new TableColumn<>("Действие");
        status.setCellValueFactory(data -> new ReadOnlyStringWrapper(data.getValue().status()));
        status.setPrefWidth(150);
        previewTable.getColumns().addAll(List.of(number, fullName, status));
        previewTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        previewTable.setPlaceholder(new Label("После выбора файла и режима здесь появится предварительный просмотр."));
        previewTable.setPrefHeight(200);

        problems.setEditable(false);
        problems.setWrapText(true);
        problems.setPrefRowCount(3);
        problems.setVisible(false);
        problems.setManaged(false);
        summary.setWrapText(true);
        summary.getStyleClass().add("hint-text");
    }

    /**
     * Настраивает кнопку запуска импорта.
     * @return настроенный компонент интерфейса
     */
    private HBox createImportActions() {
        importButton.getStyleClass().add("catalog-primary-button");
        importButton.setDisable(true);
        importButton.setOnAction(event -> performImport());
        HBox actions = new HBox(importButton);
        actions.setAlignment(Pos.CENTER_RIGHT);
        return actions;
    }

    /**
     * Показывает название режима и краткую справку по наведению на ⓘ.
     * @param button кнопка интерфейса
     * @param help текст подсказки
     * @return настроенный компонент интерфейса
     */
    private HBox modeRow(RadioButton button, String help) {
        Label info = new Label("ⓘ");
        info.getStyleClass().add("catalog-help-icon");
        info.setAccessibleText("Описание режима: " + help);
        HelpTooltips.install(info, help,
                400, 300, true);
        HBox line = new HBox(8, button, info);
        line.setAlignment(Pos.CENTER_LEFT);
        return line;
    }

    /**
     * Формирует заголовок со справкой по наведению на ⓘ.
     * @param title заголовок или название
     * @param help текст подсказки
     * @return настроенный компонент интерфейса
     */
    private HBox heading(String title, String help) {
        Label label = new Label(title);
        label.getStyleClass().add("card-heading");
        Label info = new Label("ⓘ");
        info.getStyleClass().add("catalog-help-icon");
        HelpTooltips.install(info, help,
                380, 300, false);
        HBox box = new HBox(8, label, info);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    /**
     * Выбирает CSV-файл через диалог Windows и выполняет предварительную проверку.
     */
    private void pickFile() {
        if (groupChoice.getValue() == null) {
            warning("Сначала создайте и выберите группу.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Импорт списка студентов");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV-файлы (*.csv)", "*.csv"));
        if (owner == null && getScene() != null) owner = getScene().getWindow();
        java.io.File file = chooser.showOpenDialog(owner);
        if (file == null) return;
        try {
            parsed = parser.parse(file.toPath());
            if (!parsed.valid()) {
                LOGGER.warn("CSV не прошёл проверку формата и содержимого");
            }
            fileLabel.setText(file.getName());
            updatePreview();
        } catch (IOException exception) {
            LOGGER.warn("Не удалось прочитать CSV: {}", exception.getClass().getSimpleName());
            resetPreview();
            warning("Не удалось прочитать CSV: " + exception.getMessage() +
                    "\nУбедитесь, что файл сохранён в UTF-8.");
        }
    }

    /**
     * Пересчитывает ожидаемые операции по CSV, не изменяя базу данных.
     */
    private void updatePreview() {
        previewTable.getItems().clear();
        boolean selectedMode = modes.getSelectedToggle() != null;
        boolean valid = selectedMode && parsed != null && parsed.valid() && groupChoice.getValue() != null;
        importButton.setDisable(!valid);
        problems.setVisible(parsed != null && !parsed.errors().isEmpty());
        problems.setManaged(problems.isVisible());
        problems.setText(parsed == null ? "" : String.join("\n", parsed.errors()));

        boolean destructive = fullReplaceMode.isSelected();
        modeWarning.setVisible(destructive);
        modeWarning.setManaged(destructive);
        if (destructive) {
            modeWarning.setText("Внимание: полная замена удаляет прежних студентов группы и их учебные результаты. " +
                    "Перед удалением будет создана резервная копия SQLite.");
        }
        if (!valid) {
            if (parsed != null && !parsed.errors().isEmpty()) {
                summary.setText("Обнаружены ошибки. Исправьте CSV перед импортом.");
            } else if (!selectedMode) {
                summary.setText("Выберите режим импорта. Пока он не выбран, сохранение недоступно.");
            } else {
                summary.setText("Выберите группу и CSV-файл для предварительного просмотра.");
            }
            return;
        }
        try {
            List<Student> existingStudents = repository.findStudents(groupChoice.getValue().id(), true);
            if (newListMode.isSelected() && !existingStudents.isEmpty()) {
                importButton.setDisable(true);
                summary.setText("В группе уже есть студенты. " +
                        "«Добавить новый список» доступно только для пустой группы. " +
                        "Выберите другой режим импорта.");
                return;
            }
            populatePreview(existingStudents);
        } catch (SQLException exception) {
            LOGGER.warn("Не удалось получить текущий список студентов: {}", exception.getClass().getSimpleName());
            importButton.setDisable(true);
            summary.setText("Не удалось получить текущий список: " + exception.getMessage());
        }
    }

    /**
     * Заполняет таблицу предварительного просмотра и подсчитывает изменения.
     * @param existingStudents текущий состав группы
     */
    private void populatePreview(List<Student> existingStudents) {
        Set<String> existing = new HashSet<>();
        for (Student student : existingStudents) {
            existing.add(key(student.fullName()));
        }
        int newCount = 0;
        int unchangedCount = 0;
        for (StudentCsvParser.CsvStudent student : parsed.students()) {
            boolean present = existing.contains(key(student.name()));
            String action;
            if (fullReplaceMode.isSelected()) {
                action = "Добавить заново";
                newCount++;
            } else if (!present) {
                action = "Добавить";
                newCount++;
            } else {
                action = "Уже в группе";
                unchangedCount++;
            }
            previewTable.getItems().add(new PreviewRow(student.line(), student.name(), action));
        }
        if (newListMode.isSelected()) {
            summary.setText("Новый список: будет добавлено " + parsed.students().size() +
                    " студентов в пустую группу.");
        } else if (fullReplaceMode.isSelected()) {
            for (Student old : existingStudents) {
                previewTable.getItems().add(new PreviewRow(0, old.fullName(), "Удалить"));
            }
            summary.setText("Полная замена: удалить прежних записей — " + existingStudents.size() +
                    "; добавить из файла — " + parsed.students().size() + ".");
        } else {
            summary.setText("В файле: " + parsed.students().size() + "; новых: " + newCount +
                    "; уже в группе: " + unchangedCount + ".");
        }
    }

    /**
     * После явного подтверждения выполняет выбранный импорт одной транзакцией.
     */
    private void performImport() {
        if (parsed == null || !parsed.valid() || groupChoice.getValue() == null
                || modes.getSelectedToggle() == null) return;
        StudentRepository.ImportMode mode = fullReplaceMode.isSelected()
                ? StudentRepository.ImportMode.FULL_REPLACE
                : newListMode.isSelected() ? StudentRepository.ImportMode.NEW_LIST
                : StudentRepository.ImportMode.ADD;

        String groupName = groupChoice.getValue().name();
        String question = switch (mode) {
            case FULL_REPLACE -> "Полностью заменить список группы «" + groupName + "»?\n\n" +
                    "ВСЕ прежние записи студентов этой группы будут удалены. " +
                    "Связанная с ними история успеваемости также будет удалена. " +
                    "Перед операцией будет создана резервная копия базы данных.";

            case ADD -> "Добавить студентов из файла в группу «" + groupName + "»?\n" +
                    "Существующие записи не будут удалены.";
            case NEW_LIST -> "Создать новый список студентов в группе «" + groupName + "»?\n" +
                    "Операция возможна только если группа пока не содержит студентов.";
        };
        ButtonType confirm = new ButtonType(mode == StudentRepository.ImportMode.FULL_REPLACE
                ? "Полностью заменить" : "Подтвердить", ButtonBar.ButtonData.OK_DONE);
        Alert dialog = new Alert(mode == StudentRepository.ImportMode.FULL_REPLACE
                ? Alert.AlertType.WARNING : Alert.AlertType.CONFIRMATION,
                question, confirm, ButtonType.CANCEL);
        dialog.setTitle("Подтверждение импорта");
        dialog.setHeaderText("Проверьте выбранный режим перед сохранением");
        if (owner != null) dialog.initOwner(owner);
        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isEmpty() || answer.get() != confirm) return;

        try {
            StudentRepository.ImportResult result = repository.importStudents(
                    groupChoice.getValue().id(), parsed.students(), mode);
            String message = "Добавлено: " + result.added() + "\n" +
                    "Без изменений: " + result.unchanged() + "\n" +
                    "Удалено при полной замене: " + result.deleted();
            if (result.backupPath() != null) {
                message += "\n\nРезервная копия БД:\n" + result.backupPath();
            }
            Alert success = new Alert(Alert.AlertType.INFORMATION, message, ButtonType.OK);
            success.setTitle("Импорт завершён");
            success.setHeaderText("Список студентов сохранён");
            if (owner != null) success.initOwner(owner);
            success.showAndWait();
            modes.selectToggle(null);
            updatePreview();
            onImported.run();
        } catch (SQLException | IllegalArgumentException exception) {
            LOGGER.warn("Импорт студентов не выполнен: {}", exception.getClass().getSimpleName());
            warning("Импорт не выполнен, изменения в списке не сохранены.\n" +
                    exception.getMessage() + "\nПроверьте связи с учебными результатами.");
        }
    }

    /**
     * Очищает выбранный CSV и его предварительный просмотр.
     */
    private void resetPreview() {
        parsed = null;
        fileLabel.setText("CSV-файл не выбран");
        previewTable.getItems().clear();
        problems.setVisible(false);
        problems.setManaged(false);
        problems.clear();
        updatePreview();
    }

    /**
     * Выводит предупреждение без аварийного закрытия программы.
     * @param text отображаемый текст
     */
    private void warning(String text) {
        Alert alert = new Alert(Alert.AlertType.WARNING, text, ButtonType.OK);
        alert.setTitle("Импорт студентов");
        alert.setHeaderText("Проверьте данные");
        if (owner != null) alert.initOwner(owner);
        alert.showAndWait();
    }

    /**
     * Унифицированный ключ сравнения ФИО с нормализацией пробелов и регистра.
     * @param name ФИО студента
     * @return нормализованный ключ ФИО
     */
    private String key(String name) {
        return name.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /**
     * Строка предварительного просмотра импорта.
     * @param line номер строки исходного CSV
     * @param name ФИО студента
     * @param status результат предварительной проверки строки
     */
    private record PreviewRow(int line, String name, String status) {}
}

package ru.edutrack.ui;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import ru.edutrack.db.StudentRepository;
import ru.edutrack.db.StatisticsRepository;
import ru.edutrack.db.StatisticsRepository.StudentProgress;
import ru.edutrack.db.StatisticsRepository.GroupProgress;
import ru.edutrack.db.StatisticsRepository.Snapshot;
import ru.edutrack.model.Discipline;
import ru.edutrack.model.Student;
import ru.edutrack.model.StudyGroup;
import ru.edutrack.service.StudentRosterSummary;

import java.net.URL;
import java.sql.SQLException;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/** Отображает реальных студентов выбранной группы, поиск и информационные карточки. */
public final class StudentStatisticsPane extends VBox {
    private static final Logger LOGGER = LogManager.getLogger(StudentStatisticsPane.class);
    private final StudentRepository repository;
    private final StatisticsRepository statistics;
    private final Label attendanceValue = new Label("Нет данных");
    private final Label attendanceDetails = new Label();
    private final Label practicalValue = new Label("Нет данных");
    private final Label practicalDetails = new Label();
    private final Label methodNote = new Label();
    private final Label totalValue = new Label("—");
    private final TextField searchField = new TextField();
    private final TableView<Student> studentTable = createTable();
    private final Button reloadButton = new Button("Обновить");

    private StudyGroup selectedGroup;
    private Discipline selectedDiscipline;
    private List<Student> groupStudents = List.of();
    private Snapshot snapshot;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /**
     * Данные группы и сводка для дисциплины загружаются из SQLite.
     * @param repository хранилище данных
     * @param statistics хранилище статистики
     */
    public StudentStatisticsPane(StudentRepository repository, StatisticsRepository statistics) {
        this.repository = Objects.requireNonNull(repository);
        this.statistics = Objects.requireNonNull(statistics);
        buildView();
    }

    /**
     * Создаёт две вкладки статистики и вложенный список студентов.
     */
    private void buildView() {
        setSpacing(12);
        getStyleClass().add("statistics-root");

        VBox groupPane = new VBox(18);
        groupPane.getStyleClass().add("white-card");
        Label groupTitle = new Label("Состав группы");
        groupTitle.getStyleClass().add("card-heading");
        HBox counters = new HBox(12,
                countCard("Всего студентов", totalValue));
        Label progressHeading = new Label("Успеваемость по выбранной дисциплине");
        progressHeading.getStyleClass().add("card-heading");
        HBox metrics = new HBox(12,
                metricCard("Посещаемость", attendanceValue, attendanceDetails),
                metricCard("Защита практических работ", practicalValue, practicalDetails));
        methodNote.setWrapText(true);
        methodNote.getStyleClass().add("hint-text");
        groupPane.getChildren().addAll(groupTitle, counters, progressHeading, metrics, methodNote);

        VBox studentPane = new VBox(12);
        studentPane.getStyleClass().add("white-card");
        Label instruction = new Label("Нажмите на строку студента, чтобы открыть его карточку.");
        instruction.getStyleClass().add("hint-text");
        instruction.setWrapText(true);
        searchField.setPromptText("Поиск по ФИО");
        searchField.getStyleClass().add("statistics-search");
        searchField.textProperty().addListener((observable, oldText, newText) -> refreshTable());
        HBox.setHgrow(searchField, Priority.ALWAYS);
        reloadButton.getStyleClass().add("catalog-secondary-button");
        reloadButton.setOnAction(event -> reloadSafely());
        HBox toolbar = new HBox(10, searchField, reloadButton);
        toolbar.setAlignment(Pos.CENTER_LEFT);

        VBox.setVgrow(studentTable, Priority.ALWAYS);
        studentPane.getChildren().addAll(instruction, toolbar, studentTable);
        VBox.setVgrow(studentPane, Priority.ALWAYS);

        ScrollPane groupScroll = new ScrollPane(groupPane);
        groupScroll.setFitToWidth(true);
        groupScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        groupScroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        Tab groupTab = new Tab("Группа", groupScroll);
        Tab studentsTab = new Tab("Студенты", studentPane);
        TabPane mainTabs = new TabPane(groupTab, studentsTab);
        // Стиль верхних вкладок статистики.
        mainTabs.getStyleClass().add("statistics-main-tabs");
        mainTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        mainTabs.setMinHeight(390);
        VBox.setVgrow(mainTabs, Priority.ALWAYS);
        getChildren().add(mainTabs);
    }

    /**
     * Создаёт карточку с числом студентов для вкладки «Группа».
     * @param caption текст подписи
     * @param value метка с числом студентов
     * @return настроенный компонент интерфейса
     */
    private VBox countCard(String caption, Label value) {
        VBox card = new VBox(8);
        card.getStyleClass().add("statistics-counter");
        Label label = new Label(caption);
        label.setWrapText(true);
        label.getStyleClass().add("statistics-counter-label");
        value.getStyleClass().add("statistics-counter-value");
        card.getChildren().addAll(label, value);
        card.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(card, Priority.ALWAYS);
        return card;
    }

    /**
     * Компактная сводка для одной из двух составляющих успеваемости.
     * @param caption текст подписи
     * @param percent значение процента
     * @param details подробности сообщения
     * @return настроенный компонент интерфейса
     */
    private VBox metricCard(String caption, Label percent, Label details) {
        VBox card = new VBox(9);
        card.getStyleClass().add("statistics-counter");
        Label heading = new Label(caption);
        heading.setWrapText(true);
        heading.getStyleClass().add("statistics-counter-label");
        percent.getStyleClass().add("statistics-counter-value");
        percent.setWrapText(true);
        details.getStyleClass().add("hint-text");
        details.setWrapText(true);
        if ("Посещаемость".equals(caption)) {
            Label info = new Label("ⓘ");
            info.getStyleClass().add("catalog-help-icon");
            HelpTooltips.install(info, "Посещаемость рассчитывается только по занятиям, " +
                    "выбранным для учёта в статистике.\n\n" +
                    "Чтобы изменить учитываемые занятия, перейдите в раздел " +
                    "«Посещаемость» → «Учёт в статистике». Там можно выбрать " +
                    "лекции, практические занятия или отдельные даты.\n\n" +
                    "При расчёте учитываются только выставленные отметки. " +
                    "Пустые ячейки в процент не включаются.",
                    420, 300, true);
            HBox headingWithInfo = new HBox(8, heading, info);
            headingWithInfo.setAlignment(Pos.CENTER_LEFT);
            card.getChildren().addAll(headingWithInfo, percent, details);
        } else {
            card.getChildren().addAll(heading, percent, details);
        }
        card.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(card, Priority.ALWAYS);
        return card;
    }

    /**
     * Настраивает таблицу с открытием карточки по нажатию строки.
     * @return настроенный компонент интерфейса
     */
    private TableView<Student> createTable() {
        TableView<Student> table = new TableView<>();
        // Номер строки — позиция в отображаемом алфавитном списке, а не ID SQLite.
        // После поиска и смены вкладки нумерация автоматически начинается с единицы.
        TableColumn<Student, Student> numberColumn = TableColumns.rowNumber();
        numberColumn.setPrefWidth(62);
        numberColumn.setMinWidth(54);
        numberColumn.setMaxWidth(72);
        numberColumn.setResizable(false);
        numberColumn.setSortable(false);

        TableColumn<Student, String> nameColumn = new TableColumn<>("ФИО студента");
        nameColumn.setCellValueFactory(data ->
                new ReadOnlyStringWrapper(data.getValue().fullName()));
        nameColumn.setPrefWidth(570);
        nameColumn.setSortable(false);
        table.getColumns().addAll(List.of(numberColumn, nameColumn));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPrefHeight(280);
        table.setPlaceholder(new Label("Нет студентов, подходящих под запрос."));
        table.setRowFactory(ignored -> {
            TableRow<Student> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 1
                        && !row.isEmpty()) {
                    showCard(row.getItem());
                }
            });
            return row;
        });
        return table;
    }

    /**
     * Загружает студентов из SQLite при входе в раздел и смене группы.
     * @param group текущая учебная группа или null
     * @param discipline текущая дисциплина или null
     * @throws SQLException если SQLite недоступна
     */
    public void reload(StudyGroup group, Discipline discipline) throws SQLException {
        boolean changedGroup = (selectedGroup == null ? group != null
                : group == null || selectedGroup.id() != group.id());
        selectedGroup = group;
        selectedDiscipline = discipline;
        if (changedGroup) searchField.clear();
        groupStudents = group == null ? List.of() : repository.findStudents(group.id(), true);
        totalValue.setText(group == null ? "—" : String.valueOf(groupStudents.size()));
        snapshot = group == null || discipline == null ? null
                : statistics.load(group.id(), discipline.id(), groupStudents);
        updateGroupProgress();
        refreshTable();
    }

    /**
     * Выводит групповые показатели по студентам группы, без вымышленных процентов.
     */
    private void updateGroupProgress() {
        if (snapshot == null) {
            attendanceValue.setText("Нет данных");
            practicalValue.setText("Нет данных");
            attendanceDetails.setText("Выберите группу и дисциплину на главной странице.");
            practicalDetails.setText("Выберите группу и дисциплину на главной странице.");
            methodNote.setText("Сводка рассчитывается только для выбранной дисциплины.");
            return;
        }
        GroupProgress data = snapshot.group();
        attendanceValue.setText(data.attendancePercent());
        practicalValue.setText(data.defensePercent());
        attendanceDetails.setText("Занятий: " + data.lessons() +
                ". Учитывается в статистике: " + data.countedLessons() +
                ". Выставлено отметок: " + data.marked() + " из " + data.possibleMarks() +
                ". Не отмечено: " + data.unmarked() + ".\n" +
                "+: " + data.present() + "   -: " + data.absent() +
                "   у: " + data.excused() + "   Б: " + data.sick());
        practicalDetails.setText("Всего работ: " + data.works() +
                ". Защищено: " + data.defended() + " из " + data.possibleDefenses() +
                " возможных защит.");
        methodNote.setText("Расчёт для студентов выбранной группы. Посещаемость = присутствия / " +
                "все выставленные отметки учитываемых занятий (без пустых отметок). " +
                "Типы и даты занятий настраиваются в разделе «Посещаемость». Защиты = защищённые работы / " +
                "(число студентов × число практических работ). " +
                "Если отметок или работ пока нет, вместо процента показано «Нет данных».");
    }

    /**
     * Перечитывает данные после нажатия кнопки «Обновить».
     */
    private void reloadSafely() {
        try {
            reload(selectedGroup, selectedDiscipline);
        } catch (SQLException exception) {
            LOGGER.warn("Не удалось обновить список студентов: {}", exception.getClass().getSimpleName());
            Alert alert = new Alert(Alert.AlertType.ERROR,
                    "Не удалось обновить список студентов: " + exception.getMessage(), ButtonType.OK);
            alert.setHeaderText("Ошибка чтения SQLite");
            alert.showAndWait();
        }
    }

    /**
     * Фильтрует список студентов через Stream API.
     */
    private void refreshTable() {
        String query = searchField.getText();
        List<Student> matches = StudentRosterSummary.filterByName(groupStudents, query);
        studentTable.setItems(FXCollections.observableArrayList(matches));
    }

    /**
     * Показывает реальные результаты студента.
     * @param student запись студента
     */
    private void showCard(Student student) {
        Dialog<Void> dialog = new Dialog<>();
        if (getScene() != null) dialog.initOwner(getScene().getWindow());
        dialog.setTitle("EduTrack — Карточка студента");
        dialog.setHeaderText(student.fullName());

        VBox content = new VBox(12);
        content.setPadding(new Insets(15));
        content.setMinWidth(530);
        content.getChildren().addAll(
                new Label("Группа: " + (selectedGroup == null ? "—" : selectedGroup.name())),
                new Label("Дисциплина: " + (selectedDiscipline == null ? "не выбрана" : selectedDiscipline.name())));
        if (snapshot == null || selectedGroup == null || selectedDiscipline == null) {
            content.getChildren().add(note("Сначала выберите группу и дисциплину на главной странице."));
        } else {
            StudentProgress data = snapshot.forStudent(student.id());
            if (data == null) {
                content.getChildren().add(note("Не удалось найти статистику студента. Обновите раздел."));
            } else {
                content.getChildren().add(heading("Посещаемость"));
                content.getChildren().add(note("Посещаемость: " + data.attendancePercent() +
                        ". Занятий: " + data.lessons() + ". Учтено в статистике: " +
                        data.countedLessons() + ". Выставлено отметок: " +
                        data.marked() + ". Не отмечено: " + data.unmarked() + "."));
                content.getChildren().add(note("Присутствовал (+): " + data.present() +
                        "     Без причины (-): " + data.absent() +
                        "     Уважительная (у): " + data.excused() +
                        "     Болезнь (б): " + data.sick()));
                content.getChildren().add(heading("История посещаемости"));
                try {
                    List<StatisticsRepository.LessonResult> lessons = statistics.lessonHistory(
                            selectedGroup.id(), selectedDiscipline.id(), student.id());
                    content.getChildren().addAll(historyLines(lessons.stream()
                            .map(lesson -> lesson.date().format(DATE) + " — " +
                                    lesson.mark().symbol() + " (" + lesson.mark().description() + ")")
                            .toList(), "Занятий пока нет."));
                } catch (SQLException error) {
                    LOGGER.warn("Не удалось загрузить историю посещаемости: {}", error.getClass().getSimpleName());
                    content.getChildren().add(note("Не удалось загрузить историю посещаемости: " + error.getMessage()));
                }

                content.getChildren().add(heading("Практические работы"));
                content.getChildren().add(note("Защищено: " + data.defended() + " из " +
                        data.works() + ". Выполнение: " + data.defensePercent() + "."));
                try {
                    List<StatisticsRepository.WorkResult> works = statistics.workHistory(
                            selectedGroup.id(), selectedDiscipline.id(), student.id());
                    content.getChildren().addAll(historyLines(works.stream()
                            .map(work -> "№ " + work.number() + " — " + work.title() + ": " +
                                    (work.defendedOn() == null ? "не защищена" :
                                            "защищена " + work.defendedOn().format(DATE)))
                            .toList(), "Практических работ пока нет."));
                } catch (SQLException error) {
                    LOGGER.warn("Не удалось загрузить результаты защит: {}", error.getClass().getSimpleName());
                    content.getChildren().add(note("Не удалось загрузить защиты: " + error.getMessage()));
                }
            }
        }

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(470);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        dialog.getDialogPane().setContent(scroll);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        URL css = getClass().getResource("/ru/edutrack/styles/app.css");
        if (css != null) dialog.getDialogPane().getStylesheets().add(css.toExternalForm());
        dialog.showAndWait();
    }

    /**
     * Создаёт заголовок раздела статистики.
     * @param title заголовок или название
     * @return настроенный компонент интерфейса
     */
    private Label heading(String title) {
        Label label = new Label(title);
        label.getStyleClass().add("card-heading");
        return label;
    }

    /**
     * Создаёт поясняющий текст для карточки статистики.
     * @param text отображаемый текст
     * @return настроенный компонент интерфейса
     */
    private Label note(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add("hint-text");
        return label;
    }

    /**
     * Показывает полную историю внутри прокручиваемой карточки.
     * @param lines строки входных данных
     * @param emptyText текст при отсутствии данных
     * @return список текстовых элементов
     */
    private List<Label> historyLines(List<String> lines, String emptyText) {
        return (lines.isEmpty() ? List.of(emptyText) : lines).stream()
                .map(this::note).toList();
    }
}

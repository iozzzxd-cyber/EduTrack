package ru.edutrack.controller;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import ru.edutrack.db.AttendanceRepository;
import ru.edutrack.db.CatalogRepository;
import ru.edutrack.db.StudentRepository;
import ru.edutrack.db.StatisticsRepository;
import ru.edutrack.db.PracticalRepository;
import ru.edutrack.model.Discipline;
import ru.edutrack.model.StudyGroup;
import ru.edutrack.ui.AttendanceJournalPane;
import ru.edutrack.ui.SettingsDialog;
import ru.edutrack.ui.StudentStatisticsPane;
import ru.edutrack.ui.PracticalJournalPane;

import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

/** Управляет навигацией и выбранной парой «учебная группа — дисциплина». */
public final class MainController {
    private static final Logger LOGGER = LogManager.getLogger(MainController.class);
    @FXML private BorderPane homePage;
    @FXML private VBox sectionPage;
    @FXML private StackPane sectionBody;
    @FXML private VBox sectionPlaceholder;
    @FXML private ComboBox<StudyGroup> groupBox;
    @FXML private ComboBox<Discipline> disciplineBox;
    @FXML private Label selectedContext;
    @FXML private Label currentContext;
    @FXML private Label sectionTitle;
    @FXML private Label sectionDescription;
    @FXML private Button homeButton;
    @FXML private Button attendanceButton;
    @FXML private Button practicalButton;
    @FXML private Button statisticsButton;

    private CatalogRepository repository;
    private StudentRepository students;
    private StudentStatisticsPane statisticsPane;
    private AttendanceRepository attendance;
    private AttendanceJournalPane attendanceJournalPane;
    private ScrollPane attendanceJournalScroll;
    private PracticalRepository practicals;
    private PracticalJournalPane practicalJournalPane;
    private ScrollPane practicalJournalScroll;
    private boolean refreshing;

    /**
     * Настраивает видимость стартовой страницы после загрузки FXML.
     */
    @FXML
    private void initialize() {
        showHome();
    }

    /**
     * Передаёт контроллеру доступ к SQLite и загружает учебные справочники.
     * Вызывается после FXMLLoader.load().
     * @param repository подготовленное хранилище справочников
     * @throws SQLException при недоступности базы данных
     * @param students хранилище студентов
     * @param practicals хранилище практических работ
     * @param attendance хранилище посещаемости
     * @param statistics хранилище статистики
     */
    public void setRepository(CatalogRepository repository, StudentRepository students,
                              PracticalRepository practicals, AttendanceRepository attendance,
                              StatisticsRepository statistics) throws SQLException {
        this.repository = Objects.requireNonNull(repository);
        this.students = Objects.requireNonNull(students);
        this.practicals = Objects.requireNonNull(practicals);
        this.attendance = Objects.requireNonNull(attendance);
        this.attendanceJournalPane = new AttendanceJournalPane(attendance, students);
        this.attendanceJournalScroll = new ScrollPane(attendanceJournalPane);
        this.attendanceJournalScroll.setFitToWidth(true);
        this.attendanceJournalScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        this.attendanceJournalScroll.setStyle("-fx-background-color: transparent; -fx-background: #EAF6FB;");
        this.statisticsPane = new StudentStatisticsPane(students, statistics);
        this.practicalJournalPane = new PracticalJournalPane(practicals, students);
        this.practicalJournalScroll = new ScrollPane(practicalJournalPane);
        this.practicalJournalScroll.setFitToWidth(true);
        this.practicalJournalScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        this.practicalJournalScroll.setStyle("-fx-background-color: transparent; -fx-background: #EAF6FB;");
        refreshCatalog();
    }

    /**
     * Перечитывает группы и дисциплины, сохраняя выбранные ID, если возможно.
     * @throws SQLException при ошибке SQLite
     */
    private void refreshCatalog() throws SQLException {
        if (repository == null) return;
        Long previousGroupId = groupBox.getValue() == null ? null : groupBox.getValue().id();
        Long previousDisciplineId = disciplineBox.getValue() == null ? null : disciplineBox.getValue().id();
        refreshing = true;
        try {
            List<StudyGroup> groups = repository.findGroups();
            groupBox.setItems(FXCollections.observableArrayList(groups));
            groupBox.setValue(groups.stream()
                    .filter(group -> previousGroupId != null && group.id() == previousGroupId)
                    .findFirst().orElse(groups.isEmpty() ? null : groups.getFirst()));
            refreshDisciplines(previousDisciplineId);
        } finally {
            refreshing = false;
        }
        onDisciplineChanged();
    }

    /**
     * Показывает только назначенные выбранной группе дисциплины.
     * @param preferredId идентификатор для восстановления выбора или null
     * @throws SQLException при ошибке SQLite
     */
    private void refreshDisciplines(Long preferredId) throws SQLException {
        StudyGroup group = groupBox.getValue();
        List<Discipline> disciplines = group == null
                ? List.of() : repository.findDisciplinesForGroup(group.id());
        disciplineBox.setItems(FXCollections.observableArrayList(disciplines));
        disciplineBox.setValue(disciplines.stream()
                .filter(d -> preferredId != null && d.id() == preferredId)
                .findFirst().orElse(disciplines.isEmpty() ? null : disciplines.getFirst()));
    }

    /**
     * Обновляет второй список после выбора группы.
     */
    @FXML
    private void onGroupChanged() {
        if (refreshing || repository == null) return;
        refreshing = true;
        try {
            refreshDisciplines(null);
        } catch (SQLException exception) {
            showError("Не удалось получить дисциплины", exception);
        } finally {
            refreshing = false;
        }
        onDisciplineChanged();
    }

    /**
     * Обновляет подписи с текущей группой и дисциплиной.
     */
    @FXML
    private void onDisciplineChanged() {
        if (refreshing) return;
        StudyGroup group = groupBox.getValue();
        Discipline discipline = disciplineBox.getValue();
        String context;
        if (group == null) {
            context = "Добавьте учебную группу через шестерёнку";
        } else if (discipline == null) {
            context = group.name() + "  •  Назначьте дисциплину через шестерёнку";
        } else {
            context = group.name() + "  •  " + discipline.name();
        }
        selectedContext.setText(context);
        currentContext.setText(context);
        if (sectionPage.isVisible() && sectionBody.getChildren().contains(statisticsPane)) {
            refreshStatistics();
        }
    }

    /**
     * Показывает главную страницу.
     */
    @FXML
    private void showHome() {
        if (!confirmLeavingJournal()) return;
        homePage.setVisible(true);
        homePage.setManaged(true);
        sectionPage.setVisible(false);
        sectionPage.setManaged(false);
        setActiveButton(homeButton);
    }

    /**
     * Показывает занятия и журнал посещаемости для выбранной пары.
     */
    @FXML
    private void showAttendance() {
        if (!showSection(attendanceButton, "Посещаемость", "")) return;
        if (attendanceJournalPane == null) return;
        try {
            attendanceJournalPane.reload(groupBox.getValue(), disciplineBox.getValue());
            sectionBody.getChildren().setAll(attendanceJournalScroll);
        } catch (SQLException exception) {
            showError("Не удалось загрузить посещаемость", exception);
        }
    }

    /**
     * Показывает выбор практической работы и настоящий журнал защит из SQLite.
     */
    @FXML
    private void showPractical() {
        if (!showSection(practicalButton, "Практические работы", "")) return;
        if (practicalJournalPane == null) return;
        try {
            practicalJournalPane.reload(groupBox.getValue(), disciplineBox.getValue());
            sectionBody.getChildren().setAll(practicalJournalScroll);
        } catch (SQLException exception) {
            showError("Не удалось загрузить практические работы", exception);
        }
    }

    /**
     * Показывает статистику посещаемости, защит и список студентов из SQLite.
     */
    @FXML
    private void showStatistics() {
        if (!showSection(statisticsButton, "Статистика", "")) return;
        if (statisticsPane == null) return;
        refreshStatistics();
    }

    /**
     * Перечитывает студентов по группе, выбранной на главной странице.
     */
    private void refreshStatistics() {
        if (statisticsPane == null) return;
        try {
            statisticsPane.reload(groupBox.getValue(), disciplineBox.getValue());
            sectionBody.getChildren().setAll(statisticsPane);
        } catch (SQLException exception) {
            sectionBody.getChildren().setAll(sectionPlaceholder);
            showError("Не удалось загрузить студентов", exception);
        }
    }

    /**
     * Переключает центральную панель, не создавая нового окна.
     * @param selected выбранные записи
     * @param title заголовок или название
     * @param description поясняющий текст
     * @return true, если переключение выполнено
     */
    private boolean showSection(Button selected, String title, String description) {
        if (!confirmLeavingJournal()) return false;
        homePage.setVisible(false);
        homePage.setManaged(false);
        sectionPage.setVisible(true);
        sectionPage.setManaged(true);
        sectionTitle.setText(title);
        sectionDescription.setText(description);
        sectionBody.getChildren().setAll(sectionPlaceholder);
        setActiveButton(selected);
        return true;
    }

    /**
     * Проверяет черновик текущего журнала перед закрытием главного окна.
     * @return true, если закрытие окна разрешено
     */
    public boolean confirmClosing() {
        return confirmLeavingJournal();
    }

    /**
     * Не даёт потерять несохранённые отметки при смене рабочего раздела.
     * @return true, если переход из журнала разрешён
     */
    private boolean confirmLeavingJournal() {
        if (!sectionPage.isVisible()) return true;
        if (practicalJournalPane != null && sectionBody.getChildren().contains(practicalJournalScroll)) {
            return practicalJournalPane.resolveUnsavedChanges();
        }
        if (attendanceJournalPane != null && sectionBody.getChildren().contains(attendanceJournalScroll)) {
            return attendanceJournalPane.resolveUnsavedChanges();
        }
        return true;
    }

    /**
     * Выделяет активный пункт навигации.
     * @param selected выбранные записи
     */
    private void setActiveButton(Button selected) {
        for (Button button : List.of(homeButton, attendanceButton, practicalButton,
                statisticsButton)) {
            button.getStyleClass().remove("nav-button-active");
        }
        selected.getStyleClass().add("nav-button-active");
    }

    /**
     * Открывает окно управления группами, дисциплинами и связями.
     */
    @FXML
    private void openSettings() {
        if (repository == null) return;
        SettingsDialog settings = new SettingsDialog(repository, students, practicals, () -> {
            try {
                refreshCatalog();
            } catch (SQLException exception) {
                showError("Не удалось обновить главную страницу", exception);
            }
        });
        settings.show(homePage.getScene().getWindow(), groupBox.getValue());
    }

    /**
     * Показывает сообщение об ошибке доступа к данным.
     * @param title заголовок или название
     * @param exception перехваченное исключение
     */
    private void showError(String title, SQLException exception) {
        LOGGER.warn("Ошибка главного окна: {}", exception.getClass().getSimpleName());
        Alert alert = new Alert(Alert.AlertType.ERROR, exception.getMessage(), ButtonType.OK);
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.showAndWait();
    }
}

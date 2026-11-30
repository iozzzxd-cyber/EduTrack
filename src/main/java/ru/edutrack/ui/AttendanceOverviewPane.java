package ru.edutrack.ui;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import ru.edutrack.db.AttendanceRepository;
import ru.edutrack.db.AttendanceRepository.Lesson;
import ru.edutrack.db.AttendanceRepository.Mark;
import ru.edutrack.db.StudentRepository;
import ru.edutrack.model.Discipline;
import ru.edutrack.model.Student;
import ru.edutrack.service.RussianNameOrder;
import ru.edutrack.model.StudyGroup;

import java.sql.SQLException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Общая ведомость: один студент в строке, одно занятие в столбце. Только просмотр. */
public final class AttendanceOverviewPane extends VBox {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yy");
    private final AttendanceRepository attendance;
    private final StudentRepository students;
    private final TableView<OverviewRow> table = new TableView<>();
    private final Label description = new Label();
    private TableColumn<OverviewRow, String> nameColumn;
    private int dateCount;
    private static final double NUMBER_WIDTH = 50;
    private static final double DATE_WIDTH = 70;
    private static final double NAME_MIN_WIDTH = 230;

    /**
     * Данные студента в общем журнале.
     * @param student студент
     * @param marks отметки по идентификаторам занятий
     */
    private record OverviewRow(Student student, Map<Long, Mark> marks) {}

    /**
     * Создаёт общий журнал посещаемости для просмотра сохранённых отметок.
     * @param attendance хранилище посещаемости
     * @param students хранилище студентов
     */
    public AttendanceOverviewPane(AttendanceRepository attendance, StudentRepository students) {
        this.attendance = Objects.requireNonNull(attendance);
        this.students = Objects.requireNonNull(students);
        setSpacing(12);
        getStyleClass().add("white-card");
        description.getStyleClass().add("hint-text");
        description.setText("Все занятия и студенты в одной таблице. Для изменения отметки откройте вкладку «По занятию».");
        description.setWrapText(true);
        table.getStyleClass().addAll("attendance-table", "attendance-overview-table");
        table.setPlaceholder(new Label("Выберите группу и дисциплину или создайте первое занятие."));
        TableColumns.makeReadOnly(table);
        table.setPrefHeight(540);
        table.setMinWidth(0);
        table.setMaxWidth(Double.MAX_VALUE);
        table.widthProperty().addListener((observable, oldWidth, newWidth) -> updateColumnSizing());
        VBox.setVgrow(table, Priority.ALWAYS);
        getChildren().addAll(description, table);
    }

    /**
     * Загружает сохранённые данные для выбранной группы и дисциплины и обновляет представление.
     * @param group выбранная учебная группа
     * @param discipline выбранная дисциплина
     * @throws SQLException при ошибке SQLite
     */
    public void reload(StudyGroup group, Discipline discipline) throws SQLException {
        nameColumn = null;
        table.getColumns().clear();
        table.getItems().clear();
        if (group == null || discipline == null) {
            description.setText("Сначала выберите группу и дисциплину на главной странице.");
            return;
        }
        List<Lesson> lessons = new ArrayList<>(attendance.findLessons(group.id(), discipline.id()));
        lessons.sort(Comparator.comparing(Lesson::date).thenComparingLong(Lesson::id));
        Map<Long, Map<Long, Mark>> marks = attendance.findMarksForLessons(group.id(), discipline.id());
        List<Student> active = students.findStudents(group.id(), false).stream()
                .sorted(RussianNameOrder.byName(Student::fullName)).toList();

        configureColumns(lessons);
        List<OverviewRow> view = createRows(active, lessons, marks);
        updateColumnSizing();
        table.setItems(FXCollections.observableArrayList(view));
        description.setText("Студентов: " + active.size() + ". Занятий: " + lessons.size() +
                ". Пустая серая ячейка означает, что отметка ещё не выставлена. " +
                "Чтобы изменить отметки, перейдите во вкладку «По занятию».");
    }
    /**
     * Создаёт столбцы номера, ФИО и дат занятий.
     * @param lessons занятия в хронологическом порядке
     */
    private void configureColumns(List<Lesson> lessons) {
        TableColumn<OverviewRow, OverviewRow> number = TableColumns.rowNumber();
        number.setPrefWidth(50);
        number.setMinWidth(50);
        number.setMaxWidth(50);
        number.setSortable(false);
        number.setResizable(false);
        TableColumn<OverviewRow, String> name = new TableColumn<>("ФИО студента");
        name.setCellValueFactory(value -> new ReadOnlyStringWrapper(value.getValue().student().fullName()));
        name.setPrefWidth(290);
        name.setMinWidth(NAME_MIN_WIDTH);
        nameColumn = name;
        dateCount = lessons.size();
        name.setSortable(false);
        table.getColumns().addAll(List.of(number, name));

        for (Lesson lesson : lessons) {
            TableColumn<OverviewRow, Mark> date = new TableColumn<>(lesson.date().format(DATE));
            date.setCellValueFactory(value -> new ReadOnlyObjectWrapper<>(
                    value.getValue().marks().getOrDefault(lesson.id(), Mark.UNMARKED)));
            date.setCellFactory(column -> new TableCell<>() {
                private final Label chip = new Label();
                {
                    chip.getStyleClass().add("attendance-mark-chip");
                    chip.setMinSize(32, 30);
                    chip.setAlignment(Pos.CENTER);
                }
                /**
                 * Обновляет ячейку, очищая её при отсутствии данных.
                 * @param mark отметка посещаемости
                 * @param empty признак пустой ячейки
                 */
                @Override protected void updateItem(Mark mark, boolean empty) {
                    super.updateItem(mark, empty);
                    if (empty || mark == null) { setGraphic(null); return; }
                    chip.setText(mark.symbol());
                    chip.getStyleClass().removeAll("attendance-mark-present", "attendance-mark-absent",
                            "attendance-mark-excused", "attendance-mark-sick", "attendance-mark-unmarked");
                    chip.getStyleClass().add("attendance-mark-" + mark.name().toLowerCase(Locale.ROOT));
                    setGraphic(chip);
                    setAlignment(Pos.CENTER);
                }
            });
            date.setPrefWidth(70);
            date.setMinWidth(70);
            date.setMaxWidth(DATE_WIDTH);
            date.setSortable(false);
            date.setResizable(false);
            table.getColumns().add(date);
        }
    }

    /**
     * Собирает отметки каждого студента по всем занятиям.
     * @param active студенты группы
     * @param lessons занятия группы
     * @param marks отметки по занятиям и студентам
     * @return строки общего журнала
     */
    private List<OverviewRow> createRows(List<Student> active, List<Lesson> lessons,
                                        Map<Long, Map<Long, Mark>> marks) {
        List<OverviewRow> view = new ArrayList<>();
        for (Student student : active) {
            Map<Long, Mark> byLesson = new HashMap<>();
            for (Lesson lesson : lessons) {
                byLesson.put(lesson.id(), marks.getOrDefault(lesson.id(), Map.of())
                        .getOrDefault(student.id(), Mark.UNMARKED));
            }
            view.add(new OverviewRow(student, byLesson));
        }
        return view;
    }

    /**
     * Заполняет доступную ширину столбцом ФИО; при большом числе дат сохраняет прокрутку.
     */
    private void updateColumnSizing() {
        if (nameColumn == null) return;
        double minimum = NUMBER_WIDTH + NAME_MIN_WIDTH + dateCount * DATE_WIDTH;
        // Запас учитывает границы таблицы и вертикальную полосу прокрутки.
        boolean fits = table.getWidth() >= minimum + 22;
        if (fits) {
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
}

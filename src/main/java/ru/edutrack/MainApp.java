package ru.edutrack;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.stage.Stage;
import ru.edutrack.controller.MainController;
import ru.edutrack.db.AttendanceRepository;
import ru.edutrack.db.CatalogRepository;
import ru.edutrack.db.Database;
import ru.edutrack.db.PracticalRepository;
import ru.edutrack.db.StudentRepository;
import ru.edutrack.db.StatisticsRepository;

import java.nio.file.Path;
import java.util.Objects;

/** Точка входа: инициализация SQLite и запуск главного окна EduTrack. */
public final class MainApp extends Application {
    private static final Logger LOGGER = LogManager.getLogger(MainApp.class);

    /**
     * Создаёт базу данных и отображает главный экран приложения.
     * @param stage главное окно JavaFX
     */
    @Override
    public void start(Stage stage) {
        LOGGER.info("Запуск EduTrack");
        try {
            Database database = new Database(Path.of("data", "edutrack.db"));
            database.initialize();

            FXMLLoader loader = new FXMLLoader(Objects.requireNonNull(
                    getClass().getResource("/ru/edutrack/views/main.fxml")));
            Parent root = loader.load();
            MainController controller = loader.getController();
            controller.setRepository(new CatalogRepository(database), new StudentRepository(database),
                    new PracticalRepository(database), new AttendanceRepository(database),
                    new StatisticsRepository(database));

            Scene scene = new Scene(root, 1100, 700);
            scene.getStylesheets().add(Objects.requireNonNull(
                    getClass().getResource("/ru/edutrack/styles/app.css")).toExternalForm());
            stage.setTitle("EduTrack — Учёт успеваемости");
            stage.setMinWidth(900);
            stage.setMinHeight(600);
            stage.setScene(scene);
            stage.setOnCloseRequest(event -> {
                if (!controller.confirmClosing()) event.consume();
            });
            stage.show();
            LOGGER.info("Главное окно EduTrack открыто");
        } catch (Exception exception) {
            LOGGER.error("Не удалось запустить EduTrack: {}", exception.getClass().getSimpleName());
            Alert alert = new Alert(Alert.AlertType.ERROR,
                    "Не удалось запустить программу. Подробности:\n" + exception.getMessage(),
                    ButtonType.OK);
            alert.setHeaderText("Ошибка запуска EduTrack");
            alert.showAndWait();
            Platform.exit();
        }
    }

    /**
     * Регистрирует штатное завершение приложения.
     */
    @Override
    public void stop() {
        LOGGER.info("EduTrack завершил работу");
    }

    /**
     * Запускает JavaFX.
     * @param args аргументы командной строки
     */
    public static void main(String[] args) {
        launch(args);
    }
}

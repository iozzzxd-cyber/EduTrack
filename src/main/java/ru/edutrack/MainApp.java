
package ru.edutrack;

import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

public class MainApp extends Application {

    @Override
    public void start(Stage stage) {
        Label title = new Label("EduTrack");
        title.setStyle(
                "-fx-font-size: 26px;" +
                        "-fx-text-fill: #17648C;" +
                        "-fx-font-weight: bold;"
        );

        Label message = new Label("Среда разработки готова!");

        Button button = new Button("Начать работу");
        button.setStyle(
                "-fx-background-color: #F47721;" +
                        "-fx-text-fill: white;"
        );

        button.setOnAction(event ->
                message.setText("JavaFX успешно работает!")
        );

        VBox root = new VBox(20, title, message, button);
        root.setPadding(new Insets(30));
        root.setStyle("-fx-background-color: #EAF6FB;");

        Scene scene = new Scene(root, 500, 300);

        stage.setTitle("EduTrack");
        stage.setScene(scene);
        stage.show();
    }

    public static void main(String[] args) {
        launch(args);
    }
}

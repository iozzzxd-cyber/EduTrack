package ru.edutrack;

/** Точка входа при запуске исполняемого JAR из консоли. */
public final class Launcher {
    /** Запрещает создание экземпляров служебного класса. */
    private Launcher() {
    }

    /**
     * Передаёт запуск приложению JavaFX через обычный Java-класс.
     * @param args аргументы командной строки
     */
    public static void main(String[] args) {
        MainApp.main(args);
    }
}

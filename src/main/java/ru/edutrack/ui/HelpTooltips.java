package ru.edutrack.ui;

import javafx.scene.Node;
import javafx.scene.control.Tooltip;
import javafx.util.Duration;

/** Переиспользуемое создание всплывающих подсказок. */
final class HelpTooltips {
    /**
     * Запрещает создание экземпляров служебного класса подсказок.
     */
    private HelpTooltips() {
    }

    /**
     * Устанавливает подсказку с заданной шириной, задержкой и существующим стилем.
     * @param target целевой элемент
     * @param text отображаемый текст
     * @param width ширина в пикселях
     * @param delayMillis задержка появления подсказки в миллисекундах
     * @param catalogStyle признак использования стиля подсказок справочника
     */
    static void install(Node target, String text, double width, double delayMillis, boolean catalogStyle) {
        Tooltip tooltip = new Tooltip(text);
        tooltip.setWrapText(true);
        tooltip.setMaxWidth(width);
        tooltip.setShowDelay(Duration.millis(delayMillis));
        if (catalogStyle) {
            tooltip.getStyleClass().add("catalog-help-tooltip");
        }
        Tooltip.install(target, tooltip);
    }
}

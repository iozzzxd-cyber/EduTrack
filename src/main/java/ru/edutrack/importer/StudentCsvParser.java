package ru.edutrack.importer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Читает CSV и проверяет ФИО до любых изменений базы данных. */
public final class StudentCsvParser {
    private static final long MAX_BYTES = 2_000_000;
    private static final int MAX_STUDENTS = 2_000;

    /**
     * Проверенная строка CSV со студентом.
     * @param line номер строки исходного CSV
     * @param name ФИО студента
     */
    public record CsvStudent(int line, String name) {}

    /**
     * Результат предварительного разбора CSV.
     * @param students список проверенных студентов
     * @param errors список обнаруженных ошибок
     */
    public record Preview(List<CsvStudent> students, List<String> errors) {
        /**
         * Проверяет результат предварительного разбора CSV.
         * @return удалось ли проверить файл без ошибок
         */
        public boolean valid() {
            return errors.isEmpty() && !students.isEmpty();
        }
    }

    /**
     * Разбирает UTF-8 CSV (одна колонка ФИО либо Фамилия;Имя;Отчество).
     * @param file путь к файлу
     * @return результат предварительной проверки CSV
     * @throws IOException при ошибке файлового ввода-вывода
     */
    public Preview parse(Path file) throws IOException {
        if (!Files.isRegularFile(file)) throw new IOException("Выберите существующий CSV-файл.");
        if (Files.size(file) > MAX_BYTES) throw new IOException("Файл слишком большой (не более 2 МБ).");
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        List<LineRecord> records = records(text);
        List<CsvStudent> students = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        Set<String> names = new HashSet<>();
        char delimiter = chooseDelimiter(records);
        boolean first = true;
        for (LineRecord record : records) {
            if (record.text().isBlank()) continue;
            if (students.size() >= MAX_STUDENTS) {
                errors.add("В файле более " + MAX_STUDENTS + " студентов.");
                break;
            }
            try {
                List<String> fields = splitFields(record.text(), delimiter);
                if (first && isHeader(fields)) {
                    first = false;
                    continue;
                }
                first = false;
                String name = fields.size() == 1 ? fields.getFirst() : String.join(" ", fields);
                name = normalizeName(name);
                String key = name.toLowerCase(Locale.ROOT);
                if (!names.add(key)) {
                    errors.add("Строка " + record.line() + ": повторяется ФИО «" + name + "».");
                } else {
                    students.add(new CsvStudent(record.line(), name));
                }
            } catch (IllegalArgumentException exception) {
                errors.add("Строка " + record.line() + ": " + exception.getMessage());
            }
        }
        if (students.isEmpty() && errors.isEmpty()) errors.add("В CSV не найдено ни одного студента.");
        return new Preview(List.copyOf(students), List.copyOf(errors));
    }

    /**
     * Проверяет ФИО и приводит повторяющиеся пробелы к одному.
     * @param value исходное ФИО
     * @return проверенное ФИО с одиночными пробелами
     */
    public static String normalizeName(String value) {
        String name = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (name.length() < 3 || name.length() > 160) {
            throw new IllegalArgumentException("ФИО должно содержать от 3 до 160 символов.");
        }
        if (!name.matches("[\\p{L}\\p{M} .’'\\-]+") || name.chars().noneMatch(Character::isLetter)) {
            throw new IllegalArgumentException("В ФИО допустимы буквы, пробелы, дефисы, точки и апострофы.");
        }
        return name;
    }

    /**
     * Выделяет логические строки, не обрывая кавычки внутри CSV-полей.
     * @param text отображаемый текст
     * @return список логических записей CSV
     */
    private List<LineRecord> records(String text) {
        List<LineRecord> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        int line = 1;
        int recordLine = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    current.append('"').append('"');
                    i++;
                    continue;
                }
                quoted = !quoted;
            }
            if ((c == '\n' || c == '\r') && !quoted) {
                result.add(new LineRecord(recordLine, current.toString()));
                current.setLength(0);
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                line++;
                recordLine = line;
            } else {
                if (c == '\n') line++;
                current.append(c);
            }
        }
        if (!current.isEmpty()) result.add(new LineRecord(recordLine, current.toString()));
        return result;
    }

    /**
     * Выбирает разделитель из первого непустого заголовка/ряда.
     * @param records записи входного файла
     * @return выбранный разделитель CSV
     */
    private char chooseDelimiter(List<LineRecord> records) {
        for (LineRecord record : records) {
            if (record.text().isBlank()) continue;
            int semi = outsideQuotes(record.text(), ';');
            int comma = outsideQuotes(record.text(), ',');
            int tab = outsideQuotes(record.text(), '\t');
            if (semi >= comma && semi >= tab && semi > 0) return ';';
            if (comma >= tab && comma > 0) return ',';
            if (tab > 0) return '\t';
            break;
        }
        return ';';
    }

    /**
     * Считает разделители, находящиеся вне кавычек.
     * @param row запись текущей строки таблицы
     * @param delimiter разделитель полей CSV
     * @return число разделителей вне кавычек
     */
    private int outsideQuotes(String row, char delimiter) {
        int count = 0;
        boolean quotes = false;
        for (int i = 0; i < row.length(); i++) {
            char c = row.charAt(i);
            if (c == '"') {
                if (quotes && i + 1 < row.length() && row.charAt(i + 1) == '"') i++;
                else quotes = !quotes;
            } else if (!quotes && c == delimiter) count++;
        }
        return count;
    }

    /**
     * Читает поля с поддержкой кавычек и удвоенных кавычек CSV.
     * @param row запись текущей строки таблицы
     * @param delimiter разделитель полей CSV
     * @return список строк
     */
    private List<String> splitFields(String row, char delimiter) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean closed = false;
        for (int i = 0; i < row.length(); i++) {
            char c = row.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < row.length() && row.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                        closed = true;
                    }
                } else field.append(c);
            } else if (c == delimiter) {
                fields.add(field.toString().strip());
                field.setLength(0);
                closed = false;
            } else if (c == '"' && field.toString().isBlank() && !closed) {
                quoted = true;
            } else if (c == '"' || (closed && !Character.isWhitespace(c))) {
                throw new IllegalArgumentException("Некорректные кавычки в CSV.");
            } else {
                field.append(c);
            }
        }
        if (quoted) throw new IllegalArgumentException("Не закрыта кавычка в CSV.");
        fields.add(field.toString().strip());
        if (fields.size() > 3) throw new IllegalArgumentException("Ожидается 1 колонка ФИО либо 2–3 колонки имени.");
        if (fields.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Одно из полей имени пустое.");
        }
        return fields;
    }

    /**
     * Определяет поддерживаемый заголовок файла.
     * @param fields поля CSV-строки
     * @return true, если поля являются поддерживаемым заголовком
     */
    private boolean isHeader(List<String> fields) {
        String first = fields.getFirst().strip().toLowerCase(Locale.ROOT);
        return first.equals("фио") || first.equals("ф.и.о.") || first.equals("full_name")
                || first.equals("фамилия") || first.equals("surname") || first.equals("student");
    }

    /**
     * Логическая строка CSV с номером исходной строки.
     * @param line номер строки исходного CSV
     * @param text содержимое строки
     */
    private record LineRecord(int line, String text) {}
}

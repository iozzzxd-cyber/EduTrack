package ru.edutrack.importer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Тесты корректных и некорректных CSV до импорта. */
class StudentCsvParserTest {
    @TempDir Path temp;
    private final StudentCsvParser parser = new StudentCsvParser();

    /** Проверяет UTF-8, заголовок, BOM и ФИО из одной колонки. */
    @Test void readsOneColumn() throws IOException {
        Path csv = temp.resolve("students.csv");
        Files.writeString(csv, "\uFEFFФИО\nИванов Иван Иванович\nПетрова Анна Олеговна\n", StandardCharsets.UTF_8);
        StudentCsvParser.Preview preview = parser.parse(csv);
        assertTrue(preview.valid());
        assertEquals(2, preview.students().size());
        assertEquals("Петрова Анна Олеговна", preview.students().get(1).name());
    }

    /** Проверяет разбор трёх столбцов, разделённых точкой с запятой. */
    @Test void readsThreeColumns() throws IOException {
        Path csv = temp.resolve("three.csv");
        Files.writeString(csv, "Фамилия;Имя;Отчество\nСмирнов;Артём;Олегович\n");
        StudentCsvParser.Preview result = parser.parse(csv);
        assertTrue(result.valid());
        assertEquals("Смирнов Артём Олегович", result.students().getFirst().name());
    }

    /** Не позволяет повторять ФИО, даже если регистр букв различается. */
    @Test void duplicateBlocksImport() throws IOException {
        Path csv = temp.resolve("dupe.csv");
        Files.writeString(csv, "ФИО\nИванов Иван Иванович\nиванов   иван   иванович\n");
        StudentCsvParser.Preview result = parser.parse(csv);
        assertFalse(result.valid());
        assertTrue(result.errors().getFirst().contains("повторяется"));
    }

    /** Некорректные кавычки не должны проходить предварительную проверку. */
    @Test void invalidCsvBlocksImport() throws IOException {
        Path csv = temp.resolve("broken.csv");
        Files.writeString(csv, "ФИО\n\"Иванов Иван\n");
        assertFalse(parser.parse(csv).valid());
    }
}

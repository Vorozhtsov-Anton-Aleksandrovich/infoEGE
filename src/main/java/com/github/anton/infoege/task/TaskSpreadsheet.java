package com.github.anton.infoege.task;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.util.*;
import java.util.zip.ZipInputStream;

final class TaskSpreadsheet {
    static final String[] HEADERS = {"№ ЕГЭ", "Название", "Условие", "Ответ", "Тема", "Сложность",
            "Баллы", "Строк", "Столбцов", "Проверка", "Разбор", "Файлы", "Картинки"};
    static final int LIMIT = 500;

    static byte[] template() throws IOException {
        try (var book = new XSSFWorkbook()) {
            var sheet = book.createSheet("Задания");
            sheet.createFreezePane(2, 1);
            var header = sheet.createRow(0);
            var bold = book.createFont();
            bold.setBold(true);
            var title = book.createCellStyle();
            title.setFont(bold);
            var text = book.createCellStyle();
            text.setDataFormat(book.createDataFormat().getFormat("@"));
            text.setWrapText(true);
            int[] widths = {12, 28, 60, 22, 22, 15, 12, 12, 14, 18, 45, 28, 28};
            for (int i = 0; i < HEADERS.length; i++) {
                sheet.setColumnWidth(i, widths[i] * 256);
                sheet.setDefaultColumnStyle(i, text);
                var cell = header.createCell(i);
                cell.setCellValue(HEADERS[i]);
                cell.setCellStyle(title);
            }
            choices(sheet, 5, "1", "2", "3", "4", "5");
            choices(sheet, 9, "Целиком", "По строкам");
            var example = book.cloneSheet(0);
            book.setSheetName(1, "Пример");
            var row = example.createRow(1);
            String[] values = {"14", "Двоичная запись", "Запишите число 5 в двоичной системе.",
                    "101", "Системы счисления", "2", "1", "1", "1", "Целиком", "5 = 4 + 1"};
            for (int i = 0; i < values.length; i++) row.createCell(i).setCellValue(values[i]);
            var out = new ByteArrayOutputStream();
            book.write(out);
            return out.toByteArray();
        }
    }

    private static void choices(Sheet sheet, int column, String... values) {
        var helper = sheet.getDataValidationHelper();
        var rule = helper.createValidation(helper.createExplicitListConstraint(values),
                new CellRangeAddressList(1, LIMIT, column, column));
        rule.setShowErrorBox(true);
        sheet.addValidationData(rule);
    }

    record Upload(byte[] workbook, Map<String, byte[]> files) {}

    static Upload unpack(MultipartFile file) throws IOException {
        String name = Objects.toString(file.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
        if (name.endsWith(".xlsx")) return new Upload(file.getBytes(), Map.of());
        if (!name.endsWith(".zip")) throw new IllegalArgumentException("Выберите XLSX или ZIP.");
        Map<String, byte[]> files = new HashMap<>();
        byte[] book = null;
        int remaining = 40 * 1024 * 1024;
        int count = 0;
        try (var zip = new ZipInputStream(file.getInputStream())) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++count > 1500) throw new IllegalArgumentException("Слишком много файлов в ZIP.");
                String path = entry.getName();
                byte[] data = zip.readNBytes(remaining + 1);
                remaining -= data.length;
                if (remaining < 0) throw new IllegalArgumentException("После распаковки допустимо до 40 МБ.");
                if (entry.isDirectory()) continue;
                if (!path.contains("/") && path.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
                    if (book != null) throw new IllegalArgumentException("Оставьте одну книгу XLSX в корне ZIP.");
                    book = data;
                } else if (files.put(path, data) != null) {
                    throw new IllegalArgumentException("Повторяется путь в ZIP: " + path);
                }
            }
        }
        if (book == null) throw new IllegalArgumentException("Поместите книгу XLSX в корень ZIP.");
        return new Upload(book, files);
    }

    static String[] values(Row row, DataFormatter formatter) {
        String[] result = new String[HEADERS.length];
        Arrays.fill(result, "");
        if (row == null) return result;
        for (Cell cell : row) {
            int i = cell.getColumnIndex();
            if (cell.getCellType() == CellType.FORMULA || cell.getCellType() == CellType.ERROR)
                throw new IllegalArgumentException("Замените формулы и ошибки значениями.");
            String value = formatter.formatCellValue(cell);
            if (value.isBlank()) continue;
            if (i >= result.length) throw new IllegalArgumentException("Лишний столбец " + (i + 1));
            result[i] = i == 2 || i == 10 ? value : value.strip();
        }
        return result;
    }

    static TaskForm form(String[] v) {
        var f = new TaskForm();
        f.setEgeNumber(number(v, 0, null));
        f.setTitle(v[1]);
        f.setStatementMd(v[2]);
        f.setCorrectAnswer(v[3]);
        f.setTopic(v[4]);
        f.setDifficulty(number(v, 5, 3));
        f.setMaxPoints(number(v, 6, 1));
        f.setAnswerRows(number(v, 7, 1));
        f.setAnswerCols(number(v, 8, 1));
        f.setScoring(switch (v[9]) {
            case "", "Целиком" -> Scoring.ALL_OR_NOTHING;
            case "По строкам" -> Scoring.PER_ROW;
            default -> throw new IllegalArgumentException("Проверка должна быть «Целиком» или «По строкам».");
        });
        f.setSolutionEnabled(!v[10].isBlank());
        f.setSolutionMd(v[10]);
        return f;
    }

    private static Integer number(String[] values, int index, Integer fallback) {
        if (values[index].isBlank()) return fallback;
        try {
            return Integer.valueOf(values[index]);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Введите целое число в столбце «" + HEADERS[index] + "».");
        }
    }
}

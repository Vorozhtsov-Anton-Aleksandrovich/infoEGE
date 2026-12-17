package com.github.anton.infoege.task;

import com.github.anton.infoege.checking.AnswerNormalizer;
import com.github.anton.infoege.storage.FileValidator;
import jakarta.validation.Validator;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.util.*;

@Service
public class TaskImportService {
    public record Attachment(String name, FileKind kind, byte[] bytes) {}
    public record Item(int line, TaskForm form, List<Attachment> files) {}
    public record Preview(List<Item> items, List<String> errors, List<Integer> duplicates) {}

    private final Validator validator;
    private final FileValidator fileValidator;
    private final TaskRepository repository;
    private final TaskService tasks;

    public TaskImportService(Validator validator, FileValidator fileValidator, TaskRepository repository, TaskService tasks) {
        this.validator = validator;
        this.fileValidator = fileValidator;
        this.repository = repository;
        this.tasks = tasks;
    }

    public Preview preview(MultipartFile file) throws IOException {
        var upload = TaskSpreadsheet.unpack(file);
        var result = new Preview(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        var seen = new HashSet<String>();
        long total = 0;
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(upload.workbook()))) {
            var sheet = book.getSheet("Задания");
            var formatter = new DataFormatter(Locale.ROOT);
            if (sheet == null || !Arrays.equals(TaskSpreadsheet.HEADERS, TaskSpreadsheet.values(sheet.getRow(0), formatter)))
                throw new IllegalArgumentException("Проверьте лист «Задания» и заголовки по шаблону.");
            for (var row : sheet) {
                int line = row.getRowNum() + 1;
                if (line == 1) continue;
                if (line > TaskSpreadsheet.LIMIT + 1)
                    throw new IllegalArgumentException("Используйте строки со 2 по 501.");
                try {
                    var v = TaskSpreadsheet.values(row, formatter);
                    if (Arrays.stream(v).allMatch(String::isBlank)) continue;
                    var f = TaskSpreadsheet.form(v);
                    var violations = validator.validate(f);
                    if (!violations.isEmpty()) {
                        for (var violation : violations)
                            result.errors.add("Строка " + line + " — " + violation.getMessage());
                        continue;
                    }
                    if (!AnswerNormalizer.hasShape(AnswerNormalizer.parse(f.getCorrectAnswer()), f.getAnswerRows(), f.getAnswerCols()))
                        throw new IllegalArgumentException("Ожидается ответ " + f.getAnswerRows() + " × " + f.getAnswerCols());
                    if (!seen.add(f.getEgeNumber() + "\n" + f.getStatementMd()) || exists(f)) {
                        result.duplicates.add(line);
                        continue;
                    }
                    var files = new ArrayList<Attachment>();
                    attach(files, upload.files(), v[11], FileKind.ATTACHMENT);
                    attach(files, upload.files(), v[12], FileKind.IMAGE);
                    for (var attachment : files) total += attachment.bytes.length;
                    result.items.add(new Item(line, f, files));
                } catch (IllegalArgumentException ex) {
                    result.errors.add("Строка " + line + " — " + ex.getMessage());
                }
            }
        }
        if (total > 40 * 1024 * 1024) throw new IllegalArgumentException("Общий размер вложений больше 40 МБ.");
        if (result.items.isEmpty() && result.errors.isEmpty() && result.duplicates.isEmpty())
            throw new IllegalArgumentException("Лист «Задания» пуст.");
        return result;
    }

    private void attach(List<Attachment> files, Map<String, byte[]> archive, String names, FileKind kind) {
        String folder = kind == FileKind.IMAGE ? "images/" : "files/";
        for (String part : names.split(";")) {
            String name = part.strip();
            if (name.isEmpty()) continue;
            if (!name.equals(FileValidator.cleanName(name)) || files.stream().anyMatch(a -> a.name.equals(name)))
                throw new IllegalArgumentException("Укажите уникальное имя без пути: " + name);
            byte[] data = archive.get(folder + name);
            if (data == null) throw new IllegalArgumentException("В ZIP нет " + folder + name);
            String error = fileValidator.validate(name, data.length, kind == FileKind.IMAGE);
            if (error != null) throw new IllegalArgumentException(error);
            files.add(new Attachment(name, kind, data));
        }
    }

    private boolean exists(TaskForm f) {
        return repository.existsByEgeNumberAndStatementMd(f.getEgeNumber(), f.getStatementMd());
    }

    @Transactional
    public int save(Preview preview) {
        if (!preview.errors.isEmpty()) throw new IllegalArgumentException("Исправьте ошибки в файле.");
        int created = 0;
        for (Item item : preview.items) {
            if (exists(item.form)) continue;
            var task = tasks.create(item.form);
            for (var file : item.files)
                tasks.storeImportedFile(task.getId(), file.name, file.bytes, file.kind);
            created++;
        }
        return created;
    }
}

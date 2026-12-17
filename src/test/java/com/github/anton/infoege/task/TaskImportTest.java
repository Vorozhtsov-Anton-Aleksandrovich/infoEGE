package com.github.anton.infoege.task;

import com.github.anton.infoege.storage.FileValidator;
import com.github.anton.infoege.storage.StorageProperties;
import jakarta.validation.Validation;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;

import java.io.*;
import java.util.Set;
import java.util.zip.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TaskImportTest {
    private final TaskRepository repository = mock(TaskRepository.class);
    private final TaskService tasks = mock(TaskService.class);
    private final TaskImportService service = new TaskImportService(
            Validation.buildDefaultValidatorFactory().getValidator(),
            new FileValidator(new StorageProperties(null, DataSize.ofMegabytes(1), Set.of("txt"), Set.of("png"))),
            repository, tasks);

    static byte[] workbook(String[]... rows) throws IOException {
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(TaskSpreadsheet.template()))) {
            int line = 1;
            for (var values : rows) {
                var row = book.getSheetAt(0).createRow(line++);
                for (int i = 0; i < values.length; i++) row.createCell(i).setCellValue(values[i]);
            }
            var out = new ByteArrayOutputStream();
            book.write(out);
            return out.toByteArray();
        }
    }

    @Test
    void duplicatesAndInvalidRows() throws Exception {
        when(repository.existsByEgeNumberAndStatementMd(5, "Б")).thenReturn(true);
        var row = new String[]{"5", "Тест", "А", "001"};
        var data = workbook(row, row, new String[]{"5", "Б", "Б", "1"},
                new String[]{"5", "В", "В", "1 2"}, new String[]{"5", "Г", "Г", ""});
        var preview = service.preview(new MockMultipartFile("file", "test.xlsx", null, data));
        assertThat(preview.items()).hasSize(1);
        assertThat(preview.items().getFirst().form().getCorrectAnswer()).isEqualTo("001");
        assertThat(preview.duplicates()).containsExactly(3, 4);
        assertThat(preview.errors()).hasSize(2);
        assertThatThrownBy(() -> service.save(preview)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(tasks);
    }

    @Test
    void zipWithFiles() throws Exception {
        byte[] book = workbook(new String[]{"17", "А", "![](file:a.png)", "1 2", "", "", "", "1", "2",
                "По строкам", "Разбор", "17.txt", "a.png"});
        var missing = service.preview(new MockMultipartFile("file", "test.xlsx", null, book));
        assertThat(missing.errors().getFirst()).contains("files/17.txt");
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            for (String path : new String[]{"test.xlsx", "files/17.txt", "images/a.png"}) {
                zip.putNextEntry(new ZipEntry(path));
                zip.write(path.endsWith("xlsx") ? book : new byte[]{1});
            }
        }
        var preview = service.preview(new MockMultipartFile("file", "test.zip", null, out.toByteArray()));
        assertThat(preview.errors()).isEmpty();
        verifyNoInteractions(tasks);
        when(tasks.create(any())).thenReturn(new Task());
        assertThat(service.save(preview)).isOne();
        verify(tasks).storeImportedFile(null, "17.txt", new byte[]{1}, FileKind.ATTACHMENT);
        verify(tasks).storeImportedFile(null, "a.png", new byte[]{1}, FileKind.IMAGE);
    }
}

package com.github.anton.infoege.task;

import jakarta.servlet.http.HttpSession;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.UUID;

@Controller
@RequestMapping("/teacher/tasks/import")
public class TaskImportController {
    private static final String PAGE = "teacher/tasks/import";
    private record Pending(String token, TaskImportService.Preview preview) {}
    private final TaskImportService service;

    public TaskImportController(TaskImportService service) {
        this.service = service;
    }

    @GetMapping
    public String page() {
        return PAGE;
    }

    @GetMapping("/template.xlsx")
    public ResponseEntity<byte[]> template() throws IOException {
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=tasks.xlsx")
                .header("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .body(TaskSpreadsheet.template());
    }

    @PostMapping
    public String preview(@RequestParam MultipartFile file, Model model, HttpSession session) {
        session.removeAttribute(PAGE);
        try {
            var preview = service.preview(file);
            model.addAttribute("preview", preview);
            if (preview.errors().isEmpty() && !preview.items().isEmpty()) {
                var pending = new Pending(UUID.randomUUID().toString(), preview);
                session.setAttribute(PAGE, pending);
                model.addAttribute("token", pending.token);
            }
        } catch (IllegalArgumentException ex) {
            model.addAttribute("problem", ex.getMessage());
        } catch (IOException | RuntimeException ex) {
            LoggerFactory.getLogger(getClass()).warn("Task preview failed", ex);
            model.addAttribute("problem", "Не удалось проверить файл. Проверьте формат XLSX или ZIP.");
        }
        return PAGE;
    }

    @PostMapping("/confirm")
    public String confirm(@RequestParam String token, HttpSession session, Model model, RedirectAttributes redirect) {
        synchronized (session) {
            if (!(session.getAttribute(PAGE) instanceof Pending pending) || !pending.token.equals(token)) {
                model.addAttribute("problem", "Предпросмотр устарел. Проверьте файл ещё раз.");
                return PAGE;
            }
            session.removeAttribute(PAGE);
            try {
                int count = service.save(pending.preview);
                redirect.addFlashAttribute("message", "Добавлено заданий: " + count);
                return "redirect:/teacher/tasks";
            } catch (RuntimeException ex) {
                LoggerFactory.getLogger(getClass()).error("Task import failed", ex);
                model.addAttribute("problem", "Ошибка сохранения. Проверьте банк заданий и повторите загрузку.");
                return PAGE;
            }
        }
    }
}

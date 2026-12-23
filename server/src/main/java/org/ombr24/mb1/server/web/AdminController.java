package org.ombr24.mb1.server.web;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;

@Controller
@ConditionalOnWebApplication
@RequestMapping("/admin")
public class AdminController {

    public record Position(String code, boolean in70, boolean tz) {
    }

    private final UserService users;
    private final JdbcClient jdbc;
    private final AuditLog audit;

    public AdminController(UserService users, JdbcClient jdbc, AuditLog audit) {
        this.users = users;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping("/users")
    String users(Model model) {
        model.addAttribute("users", users.list());
        return "users";
    }

    @PostMapping("/users")
    String create(@RequestParam String login, @RequestParam String password,
                  @RequestParam(defaultValue = "false") boolean operator,
                  @RequestParam(defaultValue = "false") boolean admin,
                  Principal actor, RedirectAttributes redirect) {
        return run(redirect, () -> users.create(actor.getName(), login, password, operator, admin));
    }

    @PostMapping("/users/{id}")
    String update(@PathVariable long id, @RequestParam(defaultValue = "") String password,
                  @RequestParam(defaultValue = "false") boolean operator,
                  @RequestParam(defaultValue = "false") boolean admin,
                  @RequestParam(defaultValue = "false") boolean enabled,
                  Principal actor, RedirectAttributes redirect) {
        return run(redirect, () -> users.update(actor.getName(), id, password, operator, admin, enabled));
    }

    @GetMapping("/positions")
    String positions(Model model) {
        model.addAttribute("positions",
                jdbc.sql("SELECT code, in_70 AS in70, is_tz AS tz FROM position ORDER BY code").query(Position.class).list());
        return "positions";
    }

    /** Додає новий код або змінює позначки наявного. */
    @PostMapping("/positions")
    @Transactional
    public String savePosition(@RequestParam String code,
                               @RequestParam(defaultValue = "false") boolean in70,
                               @RequestParam(defaultValue = "false") boolean tz,
                               Principal actor, RedirectAttributes redirect) {
        String value = code.strip();
        if (!value.isEmpty()) {
            jdbc.sql("""
                            INSERT INTO position (code, in_70, is_tz) VALUES (?, ?, ?)
                            ON CONFLICT (code) DO UPDATE SET in_70 = excluded.in_70, is_tz = excluded.is_tz""")
                    .params(value, in70, tz).update();
            audit.write(actor.getName(), "position", null, null, null, value + ": на70=" + in70 + ", ТЗ=" + tz);
            redirect.addFlashAttribute("message", "Збережено: " + value);
        }
        return "redirect:/admin/positions";
    }

    private String run(RedirectAttributes redirect, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("message", "Збережено");
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/users";
    }
}

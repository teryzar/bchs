package org.ombr24.mb1.server.web;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

@Controller
@ConditionalOnWebApplication
@RequestMapping("/sheet")
public class SheetController {

    private final SheetService sheets;

    public SheetController(SheetService sheets) {
        this.sheets = sheets;
    }

    @GetMapping
    String sheet(@RequestParam(required = false) Long division,
                 @RequestParam(required = false) YearMonth month, Model model) {
        List<SheetService.Division> divisions = sheets.divisions();
        YearMonth shown = month != null ? month : sheets.latestMonth();
        Long selected = division != null || divisions.isEmpty() ? division : divisions.get(0).id();
        model.addAttribute("divisions", divisions);
        model.addAttribute("division", selected);
        model.addAttribute("month", shown.toString());
        model.addAttribute("days", shown.atDay(1).datesUntil(shown.atEndOfMonth().plusDays(1)).toList());
        model.addAttribute("rows", selected == null ? List.of() : sheets.rows(selected, shown));
        return "sheet";
    }

    @PostMapping("/cell")
    @ResponseBody
    ResponseEntity<SheetService.Result> cell(@RequestParam long personId,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                                             @RequestParam(defaultValue = "") String expected,
                                             @RequestParam(defaultValue = "") String value,
                                             Principal user) {
        SheetService.Result result = sheets.save(user.getName(), personId, day, expected, value);
        int status = switch (result.status()) {
            case SAVED -> 200;
            case CONFLICT -> 409;
            case UNKNOWN_CODE, UNAVAILABLE -> 422;
        };
        return ResponseEntity.status(status).body(result);
    }

    @PostMapping("/copy")
    String copy(@RequestParam long division,
                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                Principal user, RedirectAttributes redirect) {
        int copied = sheets.copyPreviousDay(user.getName(), division, day);
        redirect.addFlashAttribute("message", "Заповнено клітинок: " + copied);
        redirect.addAttribute("division", division);
        redirect.addAttribute("month", YearMonth.from(day).toString());
        return "redirect:/sheet";
    }
}

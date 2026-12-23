package org.ombr24.mb1.server.web;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

@Controller
@ConditionalOnWebApplication
@RequestMapping("/people")
public class PeopleController {

    private final PeopleService people;
    private final SheetService sheets;

    public PeopleController(PeopleService people, SheetService sheets) {
        this.people = people;
        this.sheets = sheets;
    }

    @GetMapping
    String page(@RequestParam(required = false) Long division, Model model) {
        List<SheetService.Division> divisions = sheets.divisions();
        Long selected = division != null || divisions.isEmpty() ? division : divisions.get(0).id();
        List<PeopleService.Person> all = selected == null ? List.of() : people.people(selected);
        model.addAttribute("divisions", divisions);
        model.addAttribute("division", selected);
        model.addAttribute("people", all.stream().filter(p -> p.departedOn() == null).toList());
        model.addAttribute("departed", all.stream().filter(p -> p.departedOn() != null).toList());
        model.addAttribute("attachments", selected == null ? List.of() : people.attachments(selected));
        model.addAttribute("transfers", selected == null ? List.of() : people.transfers(selected));
        model.addAttribute("commanders", selected == null ? List.of() : people.commanders(selected));
        model.addAttribute("today", LocalDate.now());
        return "people";
    }

    @PostMapping("/add")
    String add(@RequestParam long division, @RequestParam String fullName, @RequestParam String rank,
               Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.add(user.getName(), division, fullName, rank));
    }

    @PostMapping("/edit")
    String edit(@RequestParam long division, @RequestParam long person, @RequestParam String fullName,
                @RequestParam String rank, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.edit(user.getName(), person, fullName, rank, from));
    }

    @PostMapping("/depart")
    String depart(@RequestParam long division, @RequestParam long person,
                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                  Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.depart(user.getName(), person, date));
    }

    @PostMapping("/transfer")
    String transfer(@RequestParam long division, @RequestParam long person, @RequestParam long target,
                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                    Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.transfer(user.getName(), person, target, from));
    }

    @PostMapping("/transfer/cancel")
    String cancelTransfer(@RequestParam long division, @RequestParam long transfer,
                          Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.cancelTransfer(user.getName(), transfer));
    }

    @PostMapping("/restore")
    String restore(@RequestParam long division, @RequestParam long person,
                   Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.restore(user.getName(), person));
    }

    @PostMapping("/commander")
    String commander(@RequestParam long division, @RequestParam long person,
                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                     @RequestParam long expected, Principal user, RedirectAttributes redirect) {
        LocalDate day = from == null ? LocalDate.now() : from;
        return run(division, redirect, () -> people.makeCommander(user.getName(), division, person, day, expected));
    }

    @PostMapping("/commander/cancel")
    String cancelCommander(@RequestParam long division, @RequestParam long appointment,
                           Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.cancelCommander(user.getName(), appointment));
    }

    @PostMapping("/attach")
    String attach(@RequestParam long division, @RequestParam long person, @RequestParam long target,
                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                  Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.attach(user.getName(), person, target, from, to));
    }

    @PostMapping("/attachment/close")
    String close(@RequestParam long division, @RequestParam long attachment,
                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                 Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.closeAttachment(user.getName(), attachment, to));
    }

    @PostMapping("/attachment/delete")
    String delete(@RequestParam long division, @RequestParam long attachment,
                  Principal user, RedirectAttributes redirect) {
        return run(division, redirect, () -> people.deleteAttachment(user.getName(), attachment));
    }

    private String run(long division, RedirectAttributes redirect, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("message", "Збережено");
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        redirect.addAttribute("division", division);
        return "redirect:/people";
    }
}

package org.ombr24.mb1.server.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ombr24.mb1.server.importer.ExcelImportParser;
import org.ombr24.mb1.server.importer.ImportService;
import org.ombr24.mb1.server.importer.TestWorkbooks;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest(properties = "DB_PASSWORD=unused")
@AutoConfigureMockMvc
class WebIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

    @Autowired
    MockMvc mvc;
    @Autowired
    UserService users;
    @Autowired
    SheetService sheets;
    @Autowired
    ImportService importService;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void rolesEditingConflictsAndRevocation(@TempDir Path dir) throws Exception {
        TestWorkbooks.golden(dir);
        importService.save(new ExcelImportParser().parse(dir.resolve("1.xlsx"), dir.resolve("numbers.xlsx")),
                Set.of("БД"), Map.of(), Map.of());
        String password = UUID.randomUUID().toString();
        users.create("test", "operator", password, true, false);
        users.create("test", "admin", password, false, true);

        mvc.perform(get("/sheet")).andExpect(status().is3xxRedirection());

        MockHttpSession admin = login("admin", password);
        mvc.perform(get("/sheet").session(admin)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/users").session(admin)).andExpect(status().isOk());
        mvc.perform(get("/admin/positions").session(admin)).andExpect(status().isOk());

        MockHttpSession operator = login("operator", password);
        mvc.perform(get("/admin/users").session(operator)).andExpect(status().isForbidden());
        mvc.perform(get("/sheet").session(operator)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Тестенко")));

        long person = jdbc.queryForObject("SELECT min(id) FROM person", Long.class);
        cell(operator, person, "30", "КП").andExpect(status().isOk());
        // другий оператор досі бачить старе значення
        cell(operator, person, "30", "БД").andExpect(status().isConflict())
                .andExpect(jsonPath("$.current").value("КП"));
        cell(operator, person, "КП", "нема такого").andExpect(status().isUnprocessableContent());
        cell(operator, person, "КП", "").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'cell'", Integer.class))
                .isEqualTo(2);

        long division = jdbc.queryForObject("SELECT id FROM division WHERE name = '1 мр'", Long.class);
        assertThat(sheets.copyPreviousDay("operator", division, TestWorkbooks.DAY1.plusDays(2))).isPositive();
        assertThat(sheets.copyPreviousDay("operator", division, TestWorkbooks.DAY1.plusDays(2))).isZero();

        jdbc.update("UPDATE app_user SET enabled = false WHERE login = 'operator'");
        mvc.perform(get("/sheet").session(operator)).andExpect(status().is3xxRedirection());
    }

    private MockHttpSession login(String user, String password) throws Exception {
        MockHttpSession session = (MockHttpSession) mvc.perform(formLogin().user(user).password(password))
                .andExpect(redirectedUrl("/"))
                .andReturn().getRequest().getSession(false);
        mvc.perform(get("/").session(session)).andExpect(status().is3xxRedirection());
        return session;
    }

    private ResultActions cell(MockHttpSession session, long person, String expected, String value) throws Exception {
        return mvc.perform(post("/sheet/cell").session(session).with(csrf())
                .param("personId", String.valueOf(person))
                .param("day", TestWorkbooks.DAY1.toString())
                .param("expected", expected)
                .param("value", value));
    }
}

package org.ombr24.mb1.server.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Configuration
@ConditionalOnWebApplication
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder(UserService users) {
        return users.encoder();
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, UserService users, LoginGuard guard) throws Exception {
        http.authorizeHttpRequests(requests -> requests
                        .requestMatchers("/login", "/app.css").permitAll()
                        .requestMatchers("/sheet/**", "/people/**", "/reports/**").hasRole("OPERATOR")
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/", true).permitAll())
                .addFilterBefore(revokedAccounts(users), AuthorizationFilter.class)
                .addFilterBefore(bruteForce(guard), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** Заблокованому пароль навіть не перевіряється. */
    private OncePerRequestFilter bruteForce(LoginGuard guard) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                String login = request.getParameter("username");
                if ("POST".equals(request.getMethod()) && "/login".equals(request.getServletPath())
                        && guard.blocked(login == null ? "" : login.strip(), request.getRemoteAddr())) {
                    response.sendRedirect(request.getContextPath() + "/login?blocked");
                    return;
                }
                chain.doFilter(request, response);
            }
        };
    }

    /** Вимкнення, зміна ролей чи пароля завершує вже відкриті сеанси. */
    private OncePerRequestFilter revokedAccounts(UserService users) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                Authentication current = SecurityContextHolder.getContext().getAuthentication();
                var session = request.getSession(false);
                if (current != null && session != null && current.isAuthenticated()) {
                    UserService.Account account = users.find(current.getName());
                    if (account != null) {
                        String stamp = account.passwordHash() + account.operator() + account.admin() + account.enabled();
                        Object seen = session.getAttribute("accountStamp");
                        if (seen == null && account.enabled()) {
                            session.setAttribute("accountStamp", stamp);
                        } else if (!stamp.equals(seen)) {
                            session.invalidate();
                            SecurityContextHolder.clearContext();
                            response.sendRedirect(request.getContextPath() + "/login");
                            return;
                        }
                    }
                }
                chain.doFilter(request, response);
            }
        };
    }
}

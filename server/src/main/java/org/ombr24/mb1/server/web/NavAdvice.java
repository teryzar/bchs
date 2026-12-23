package org.ombr24.mb1.server.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
@ConditionalOnWebApplication
public class NavAdvice {

    @ModelAttribute("isOperator")
    boolean operator(HttpServletRequest request) {
        return request.isUserInRole("OPERATOR");
    }

    @ModelAttribute("isAdmin")
    boolean admin(HttpServletRequest request) {
        return request.isUserInRole("ADMIN");
    }
}

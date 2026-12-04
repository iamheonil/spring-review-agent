package io.github.iamheonil.reviewagent.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** React 화면 주소를 새로고침해도 index.html 을 주게 한다. */
@Controller
public class SpaForwardController {

    @GetMapping({"/", "/login", "/reviews", "/reviews/{id}", "/eval", "/eval/{id}", "/rules", "/settings"})
    public String index() {
        return "forward:/index.html";
    }
}

package edu.pesit.bustracker.controller;

import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class SchoolPuPortalController {

    @GetMapping("/school-pu")
    public String showPortalHub(HttpSession session, Model model) {
        model.addAttribute("title", "School & PU Bus Portal");
        return "school_pu_portal";
    }
}

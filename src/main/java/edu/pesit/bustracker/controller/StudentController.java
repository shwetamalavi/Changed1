package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.BusDao;
import edu.pesit.bustracker.dao.CollegeStudentDao;
import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.model.Bus;
import edu.pesit.bustracker.model.FeePayment;
import edu.pesit.bustracker.model.Route;
import edu.pesit.bustracker.model.StudentRegistration;
import edu.pesit.bustracker.service.AdminAuthService;
import edu.pesit.bustracker.service.CollegeStudentService;
import edu.pesit.bustracker.service.FeePaymentService;
import edu.pesit.bustracker.service.GoogleMapsService;
import jakarta.servlet.http.HttpSession;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/student")
public class StudentController {

    private final BusDao busDao;
    private final RouteDao routeDao;
    private final CollegeStudentDao collegeStudentDao;
    private final CollegeStudentService collegeStudentService;
    private final FeePaymentService feePaymentService;
    private final AdminAuthService adminAuthService;
    private final GoogleMapsService googleMapsService;

    public StudentController(BusDao busDao, RouteDao routeDao,
                             CollegeStudentDao collegeStudentDao,
                             CollegeStudentService collegeStudentService,
                             FeePaymentService feePaymentService,
                             AdminAuthService adminAuthService,
                             GoogleMapsService googleMapsService) {
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.collegeStudentDao = collegeStudentDao;
        this.collegeStudentService = collegeStudentService;
        this.feePaymentService = feePaymentService;
        this.adminAuthService = adminAuthService;
        this.googleMapsService = googleMapsService;
    }

    private boolean hasStudentOrActiveAdminAccess(HttpSession session) {
        String role = (String) session.getAttribute("role");
        if ("student".equalsIgnoreCase(role)) return true;
        return adminAuthService.requireActiveAdmin(session) != null;
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpSession session, Model model, RedirectAttributes redirectAttributes) {
        String role = (String) session.getAttribute("role");
        if (role == null) {
            session.setAttribute("role", "student");
            session.setAttribute("username", "student1");
            session.setAttribute("full_name", "Student / Commuter");
            role = "student";
        }

        if (!hasStudentOrActiveAdminAccess(session)) {
            redirectAttributes.addFlashAttribute("error", "Access Denied: You do not have permission to view this page.");
            return "redirect:/";
        }

        Integer userId = (Integer) session.getAttribute("user_id");
        StudentRegistration studentRegistration = (userId != null) ? collegeStudentDao.findRegistrationByUserId(userId) : null;

        List<Bus> buses = busDao.findAllBuses(null).stream()
                .filter(b -> b.getCategory() == null || "college".equalsIgnoreCase(b.getCategory()))
                .filter(b -> b.getBusName() == null || (!b.getBusName().toLowerCase().contains("school") && !b.getBusName().toLowerCase().contains("pu ")))
                .toList();

        List<Route> routes = routeDao.findAllRoutes().stream()
                .filter(r -> r.getCategory() == null || "college".equalsIgnoreCase(r.getCategory()))
                .filter(r -> r.getRouteName() == null || (!r.getRouteName().toLowerCase().contains("school") && !r.getRouteName().toLowerCase().contains("pu ")))
                .toList();

        model.addAttribute("buses", buses);
        model.addAttribute("routes", routes);
        model.addAttribute("student_registration", studentRegistration);
        model.addAttribute("fee_payments", feePaymentService.getPaymentsForStudent(userId));
        model.addAttribute("student_name", session.getAttribute("full_name"));
        model.addAttribute("google_maps_api_key", googleMapsService.getApiKey());
        model.addAttribute("google_maps_configured", googleMapsService.isGoogleApiConfigured());
        model.addAttribute("app_title", "TRANSITX-Real-Time bus Tracking and ETA System");
        model.addAttribute("college_name", "PES Institute of Technology (PESIT)");

        return "student_dashboard";
    }

    @PostMapping("/pay-fees")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> submitFeePayment(
            @RequestParam("student_name") String studentName,
            @RequestParam("student_email") String studentEmail,
            @RequestParam("usn") String usn,
            @RequestParam("department") String department,
            @RequestParam("study_year") String studyYear,
            @RequestParam("section") String section,
            @RequestParam("semester") String semester,
            @RequestParam(value = "contact_phone", required = false) String contactPhone,
            @RequestParam(value = "utr_number", required = false) String utrNumber,
            @RequestParam("receipt_file") MultipartFile receiptFile,
            HttpSession session) {
        if (!hasStudentOrActiveAdminAccess(session)) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Unauthorized access."));
        }
        Integer userId = (Integer) session.getAttribute("user_id");
        try {
            Map<String, Object> result = feePaymentService.submitFeePayment(
                    userId, studentName, studentEmail, usn, department, studyYear, section, semester,
                    contactPhone, utrNumber, receiptFile);
            return Boolean.TRUE.equals(result.get("success"))
                    ? ResponseEntity.ok(result)
                    : ResponseEntity.badRequest().body(result);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of(
                    "success", false,
                    "error", "Failed to process fee payment submission: " + e.getMessage()
            ));
        }
    }

    @GetMapping("/fee-payments")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listMyFeePayments(HttpSession session) {
        if (!hasStudentOrActiveAdminAccess(session)) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Unauthorized access."));
        }
        Integer userId = (Integer) session.getAttribute("user_id");
        List<FeePayment> payments = feePaymentService.getPaymentsForStudent(userId);
        return ResponseEntity.ok(Map.of("success", true, "payments", payments));
    }

    @GetMapping("/fee-receipts/{filename:.+}")
    public ResponseEntity<Resource> viewFeeReceipt(@PathVariable("filename") String filename, HttpSession session) {
        String role = (String) session.getAttribute("role");
        if (role == null) {
            return ResponseEntity.status(403).build();
        }
        try {
            Path p = feePaymentService.resolveStoredReceipt(filename);
            if (p == null) return ResponseEntity.notFound().build();
            Resource resource = new UrlResource(p.toUri());
            String contentType = Files.probeContentType(p);
            MediaType mediaType = (contentType != null) ? MediaType.parseMediaType(contentType) : MediaType.APPLICATION_OCTET_STREAM;
            return ResponseEntity.ok().contentType(mediaType).body(resource);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @PostMapping("/submit-usn")
    public String submitUsnLater(@RequestParam("usn") String usn,
                                 HttpSession session,
                                 RedirectAttributes redirectAttributes) {
        Integer userId = (Integer) session.getAttribute("user_id");
        String role = (String) session.getAttribute("role");
        if (userId == null || (!"student".equalsIgnoreCase(role) && !"admin".equalsIgnoreCase(role))) {
            redirectAttributes.addFlashAttribute("error", "Please sign in with your Student account to submit your USN.");
            return "redirect:/login";
        }

        Map<String, Object> result = collegeStudentService.submitStudentUsnLater(userId, usn);
        if (Boolean.TRUE.equals(result.get("success"))) {
            redirectAttributes.addFlashAttribute("success", String.valueOf(result.get("message")));
        } else {
            redirectAttributes.addFlashAttribute("error", String.valueOf(result.get("error")));
        }
        return "redirect:/student/dashboard";
    }
}

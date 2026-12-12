package edu.pesit.bustracker.service;

import edu.pesit.bustracker.dao.AdminAccountDao;
import edu.pesit.bustracker.dao.UserDao;
import edu.pesit.bustracker.model.AdminAccount;
import edu.pesit.bustracker.model.User;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class AdminAuthService {

    public static final String MSG_PENDING = "Your registration is awaiting Super Admin approval.";
    public static final String MSG_REJECTED = "Your admin registration has been rejected. Contact the Super Admin.";
    public static final String MSG_DEACTIVATED = "Your admin account has been deactivated. Contact the Super Admin.";

    private final AdminAccountDao adminAccountDao;
    private final UserDao userDao;
    private final PasswordService passwordService;

    public AdminAuthService(AdminAccountDao adminAccountDao, UserDao userDao, PasswordService passwordService) {
        this.adminAccountDao = adminAccountDao;
        this.userDao = userDao;
        this.passwordService = passwordService;
    }

    /**
     * Validates an active HTTP session in real time against MySQL `admins` and `users`.
     * Immediately invalidates the session if an Admin has been deactivated or is not APPROVED.
     */
    public AdminAccount requireActiveAdmin(HttpSession session) {
        if (session == null) return null;
        Object roleObj = session.getAttribute("role");
        String role = roleObj != null ? String.valueOf(roleObj) : "";
        if (!"admin".equalsIgnoreCase(role) && !"super_admin".equalsIgnoreCase(role)) {
            return null;
        }

        Integer adminId = (Integer) session.getAttribute("admin_id");
        Integer userId = (Integer) session.getAttribute("user_id");
        AdminAccount admin = null;
        if (adminId != null) {
            admin = adminAccountDao.findById(adminId);
        } else if (userId != null) {
            admin = adminAccountDao.findByUserId(userId);
        }

        if (admin == null || !"APPROVED".equalsIgnoreCase(admin.getApprovalStatus()) || !Boolean.TRUE.equals(admin.getActiveStatus())) {
            try { session.invalidate(); } catch (Exception ignored) {}
            return null;
        }

        if (admin.getUserId() != null) {
            User u = userDao.findById(admin.getUserId());
            if (u == null || !Boolean.TRUE.equals(u.getIsActive())) {
                try { session.invalidate(); } catch (Exception ignored) {}
                return null;
            }
        }
        return admin;
    }

    /**
     * Strictly allows ONLY the single authorized Super Admin account.
     */
    public AdminAccount requireSuperAdmin(HttpSession session) {
        AdminAccount admin = requireActiveAdmin(session);
        if (admin == null) return null;
        if (!"SUPER_ADMIN".equalsIgnoreCase(admin.getRole())) {
            return null;
        }
        if (adminAccountDao.countSuperAdmins() > 1) {
            return null;
        }
        return admin;
    }

    public boolean isSuperAdmin(AdminAccount admin) {
        return admin != null && "SUPER_ADMIN".equalsIgnoreCase(admin.getRole())
                && "APPROVED".equalsIgnoreCase(admin.getApprovalStatus())
                && Boolean.TRUE.equals(admin.getActiveStatus());
    }

    public Map<String, Object> registerAdmin(String name, String email, String phone,
                                             String department, String password, String confirmPassword) {
        String cleanName = trim(name);
        String cleanEmail = trim(email).toLowerCase(Locale.ROOT);
        String cleanPhone = trim(phone).replaceAll("[^0-9+\\-\\s]", "");
        String digitsOnly = cleanPhone.replaceAll("[^0-9]", "");
        String cleanDept = trim(department);
        String pwd = password == null ? "" : password.trim();
        String confirmPwd = confirmPassword == null ? "" : confirmPassword.trim();

        if (cleanName.isEmpty() || cleanEmail.isEmpty() || digitsOnly.isEmpty() || cleanDept.isEmpty() || pwd.isEmpty()) {
            return Map.of("success", false, "error", "All fields are required for Admin registration.");
        }
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            return Map.of("success", false, "error", "Please enter a valid Official College Email ID.");
        }
        if (digitsOnly.length() < 10) {
            return Map.of("success", false, "error", "Please enter a valid 10-digit Contact Number.");
        }
        if (pwd.length() < 6) {
            return Map.of("success", false, "error", "Password must be at least 6 characters long.");
        }
        if (!pwd.equals(confirmPwd)) {
            return Map.of("success", false, "error", "Password and Confirm Password do not match.");
        }
        if (adminAccountDao.emailExists(cleanEmail)) {
            return Map.of("success", false, "error", "An account with this email address already exists.");
        }

        String hash = passwordService.hashPassword(pwd);
        // Hardcode role='ADMIN', approval_status='PENDING', active_status=FALSE regardless of input
        AdminAccount created = adminAccountDao.registerPendingAdmin(cleanName, cleanEmail, digitsOnly, cleanDept, hash);
        return Map.of(
                "success", true,
                "admin_id", created.getAdminId(),
                "approval_status", created.getApprovalStatus(),
                "message", "Admin registration submitted! " + MSG_PENDING
        );
    }

    public Map<String, Object> authenticateAdmin(String emailOrUsername, String rawPassword) {
        String cleanId = trim(emailOrUsername);
        String pwd = rawPassword == null ? "" : rawPassword.trim();
        if (cleanId.isEmpty() || pwd.isEmpty()) {
            return Map.of("matched_admin", false);
        }

        AdminAccount admin = adminAccountDao.findByEmailOrUsername(cleanId);
        if (admin == null) {
            return Map.of("matched_admin", false);
        }

        if (!passwordService.matches(pwd, admin.getPasswordHash())) {
            return Map.of("matched_admin", true, "success", false, "error", "Invalid email ID or password.");
        }

        if ("PENDING".equalsIgnoreCase(admin.getApprovalStatus())) {
            return Map.of("matched_admin", true, "success", false, "error", MSG_PENDING);
        }
        if ("REJECTED".equalsIgnoreCase(admin.getApprovalStatus())) {
            return Map.of("matched_admin", true, "success", false, "error", MSG_REJECTED);
        }
        if (!"APPROVED".equalsIgnoreCase(admin.getApprovalStatus()) || !Boolean.TRUE.equals(admin.getActiveStatus())) {
            return Map.of("matched_admin", true, "success", false, "error", MSG_DEACTIVATED);
        }

        return Map.of("matched_admin", true, "success", true, "admin", admin);
    }

    public Map<String, Object> approveAdmin(HttpSession session, int targetAdminId) {
        AdminAccount superAdmin = requireSuperAdmin(session);
        if (superAdmin == null) {
            return Map.of("success", false, "forbidden", true, "error", "Access Denied: Only the Super Admin can approve admin accounts.");
        }
        AdminAccount target = adminAccountDao.findById(targetAdminId);
        if (target == null || "SUPER_ADMIN".equalsIgnoreCase(target.getRole())) {
            return Map.of("success", false, "error", "Target admin record not found or protected.");
        }
        adminAccountDao.approveAdmin(targetAdminId, superAdmin.getAdminId());
        return Map.of("success", true, "message", "Admin '" + target.getName() + "' has been APPROVED and activated.");
    }

    public Map<String, Object> rejectAdmin(HttpSession session, int targetAdminId) {
        AdminAccount superAdmin = requireSuperAdmin(session);
        if (superAdmin == null) {
            return Map.of("success", false, "forbidden", true, "error", "Access Denied: Only the Super Admin can reject admin accounts.");
        }
        AdminAccount target = adminAccountDao.findById(targetAdminId);
        if (target == null || "SUPER_ADMIN".equalsIgnoreCase(target.getRole())) {
            return Map.of("success", false, "error", "Target admin record not found or protected.");
        }
        adminAccountDao.rejectAdmin(targetAdminId, superAdmin.getAdminId());
        return Map.of("success", true, "message", "Admin request from '" + target.getName() + "' has been REJECTED.");
    }

    public Map<String, Object> deactivateAdmin(HttpSession session, int targetAdminId) {
        AdminAccount superAdmin = requireSuperAdmin(session);
        if (superAdmin == null) {
            return Map.of("success", false, "forbidden", true, "error", "Access Denied: Only the Super Admin can deactivate admin accounts.");
        }
        AdminAccount target = adminAccountDao.findById(targetAdminId);
        if (target == null || "SUPER_ADMIN".equalsIgnoreCase(target.getRole())) {
            return Map.of("success", false, "error", "Cannot deactivate the Super Admin or missing account.");
        }
        adminAccountDao.deactivateAdmin(targetAdminId);
        return Map.of("success", true, "message", "Admin '" + target.getName() + "' has been deactivated and all historical records remain preserved.");
    }

    public Map<String, Object> reactivateAdmin(HttpSession session, int targetAdminId) {
        AdminAccount superAdmin = requireSuperAdmin(session);
        if (superAdmin == null) {
            return Map.of("success", false, "forbidden", true, "error", "Access Denied: Only the Super Admin can reactivate admin accounts.");
        }
        AdminAccount target = adminAccountDao.findById(targetAdminId);
        if (target == null || !"APPROVED".equalsIgnoreCase(target.getApprovalStatus())) {
            return Map.of("success", false, "error", "Only previously APPROVED admin accounts can be reactivated.");
        }
        adminAccountDao.reactivateApprovedAdmin(targetAdminId);
        return Map.of("success", true, "message", "Admin '" + target.getName() + "' has been reactivated.");
    }

    public List<AdminAccount> listAllAdmins() {
        return adminAccountDao.findAllAdmins();
    }

    public List<AdminAccount> listPendingAdmins() {
        return adminAccountDao.findPendingAdmins();
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}

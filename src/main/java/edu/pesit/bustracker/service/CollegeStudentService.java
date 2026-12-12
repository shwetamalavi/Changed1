package edu.pesit.bustracker.service;

import edu.pesit.bustracker.dao.CollegeStudentDao;
import edu.pesit.bustracker.model.OfficialCollegeStudent;
import edu.pesit.bustracker.model.StudentRegistration;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class CollegeStudentService {

    private static final Pattern USN_FORMAT = Pattern.compile("^[A-Z0-9]{6,20}$");
    private static final Pattern EMAIL_FORMAT = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final CollegeStudentDao collegeStudentDao;
    private final PasswordService passwordService;
    private final SecureRandom secureRandom = new SecureRandom();

    public CollegeStudentService(CollegeStudentDao collegeStudentDao, PasswordService passwordService) {
        this.collegeStudentDao = collegeStudentDao;
        this.passwordService = passwordService;
    }

    public static String normalizeSpaces(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public static String normalizePhone(String phone) {
        if (phone == null) return "";
        String digits = phone.replaceAll("[^0-9]", "");
        return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
    }

    public static String normalizeDepartment(String dept) {
        String d = normalizeSpaces(dept);
        if (d.contains("computer science") || d.equals("cse") || d.equals("cs")) return "computer science";
        if (d.contains("information science") || d.equals("ise") || d.equals("is")) return "information science";
        if (d.contains("electronics") && d.contains("communication") || d.equals("ece")) return "electronics & communication";
        if (d.contains("electrical") || d.equals("eee")) return "electrical";
        if (d.contains("mechanical") || d.equals("me")) return "mechanical";
        if (d.contains("civil") || d.equals("ce")) return "civil";
        if (d.contains("artificial intelligence") || d.contains("ai") || d.contains("aiml")) return "ai & ml";
        if (d.contains("biotech")) return "biotechnology";
        return d;
    }

    public static String normalizeYear(String year) {
        String y = normalizeSpaces(year);
        if (y.equals("1") || y.startsWith("1st") || y.contains("first")) return "1st year";
        if (y.equals("2") || y.startsWith("2nd") || y.contains("second")) return "2nd year";
        if (y.equals("3") || y.startsWith("3rd") || y.contains("third")) return "3rd year";
        if (y.equals("4") || y.startsWith("4th") || y.contains("fourth") || y.contains("final")) return "4th year";
        return y;
    }

    public boolean matchesOfficialRecord(OfficialCollegeStudent official,
                                         String fullName, String department, String yearOfStudy,
                                         String email, String phone) {
        if (official == null) return false;
        if (!normalizeSpaces(official.getFullName()).equals(normalizeSpaces(fullName))) return false;
        if (!normalizeDepartment(official.getDepartment()).equals(normalizeDepartment(department))) return false;
        if (!normalizeYear(official.getYearOfStudy()).equals(normalizeYear(yearOfStudy))) return false;
        if (!normalizeSpaces(official.getEmail()).equals(normalizeSpaces(email))) return false;
        String offPhone = normalizePhone(official.getPhone());
        String inpPhone = normalizePhone(phone);
        return !offPhone.isEmpty() && offPhone.equals(inpPhone);
    }

    /**
     * Verifies student details strictly against Official Student Records before issuing a one-time
     * verification code. Uses a uniform non-enumerating message on any mismatch or unknown USN/ID.
     */
    public Map<String, Object> requestVerificationOtp(
            String usnOrStudentId, String fullName, String department,
            String yearOfStudy, String email, String phone) {

        Map<String, Object> resp = new LinkedHashMap<>();
        OfficialCollegeStudent official = collegeStudentDao.findByIdentifier(usnOrStudentId);

        if (official == null || !matchesOfficialRecord(official, fullName, department, yearOfStudy, email, phone)) {
            resp.put("success", false);
            resp.put("error", "Verification failed. Entered details could not be matched with Official Student Records. Please verify your entries or contact Transport Admin.");
            return resp;
        }

        if (Boolean.TRUE.equals(official.getRegistrationCompleted())
                || collegeStudentDao.findRegistrationByOfficialId(official.getId()) != null) {
            resp.put("success", false);
            resp.put("already_registered", true);
            resp.put("error", "Registration is already completed for this official student record. Please sign in through the Student Login page.");
            return resp;
        }

        String otp = String.format("%06d", 100000 + secureRandom.nextInt(900000));
        String otpHash = passwordService.hashPassword(otp);
        collegeStudentDao.saveOtp(official.getId(), otpHash, LocalDateTime.now().plusMinutes(10));

        resp.put("success", true);
        resp.put("official_student_id", official.getId());
        resp.put("usn_status", official.getUsnVerificationStatus());
        resp.put("masked_email", maskEmail(official.getEmail()));
        resp.put("otp_preview", otp);
        resp.put("message", "Identity verified against Official Student Records. Enter the 6-digit verification code (" + otp + ") and set your password.");
        return resp;
    }

    /**
     * Completes student registration after verifying details against Official Student Records,
     * validating OTP, checking duplicate account prevention, and hashing the password.
     */
    public Map<String, Object> registerVerifiedStudent(
            String usnOrStudentId, String fullName, String department, String yearOfStudy,
            String email, String phone, String username, String verificationCode,
            String password, String confirmPassword) {

        Map<String, Object> resp = new LinkedHashMap<>();

        if (password == null || confirmPassword == null || !password.equals(confirmPassword)) {
            resp.put("success", false);
            resp.put("error", "Passwords do not match.");
            return resp;
        }
        if (password.length() < 6) {
            resp.put("success", false);
            resp.put("error", "Password must be at least 6 characters long.");
            return resp;
        }

        OfficialCollegeStudent official = collegeStudentDao.findByIdentifier(usnOrStudentId);
        if (official == null || !matchesOfficialRecord(official, fullName, department, yearOfStudy, email, phone)) {
            resp.put("success", false);
            resp.put("error", "Verification failed. Entered details do not match Official Student Records. Please check your entries or contact Transport Admin.");
            return resp;
        }

        if (Boolean.TRUE.equals(official.getRegistrationCompleted())
                || collegeStudentDao.findRegistrationByOfficialId(official.getId()) != null) {
            resp.put("success", false);
            resp.put("error", "An account has already been registered for this student record. Please sign in on the Student Login page.");
            return resp;
        }

        if (collegeStudentDao.userEmailExists(official.getEmail())) {
            resp.put("success", false);
            resp.put("error", "An account with this official email already exists. Please sign in on the Student Login page.");
            return resp;
        }

        if (username != null && !username.isBlank() && collegeStudentDao.usernameExists(username)) {
            resp.put("success", false);
            resp.put("error", "Username is already taken. Please choose another username or leave blank to auto-assign.");
            return resp;
        }

        boolean otpOk = collegeStudentDao.verifyAndConsumeOtp(official.getId(), verificationCode, passwordService);
        if (!otpOk) {
            resp.put("success", false);
            resp.put("error", "Invalid or expired verification code. Click 'Verify Details & Send Code' or enter your Admin-approved verification PIN.");
            return resp;
        }

        String finalUsername = collegeStudentDao.deriveUniqueUsername(username, official);
        String passwordHash = passwordService.hashPassword(password);
        String identifierUsed = usnOrStudentId != null ? usnOrStudentId.trim().toUpperCase(Locale.ROOT) : official.getStudentId();

        StudentRegistration reg = collegeStudentDao.completeStudentRegistration(
                official.getId(), identifierUsed, finalUsername, passwordHash);

        resp.put("success", true);
        resp.put("registration", reg);
        resp.put("username", finalUsername);
        resp.put("usn_status", reg.getUsnVerificationStatus());
        return resp;
    }

    /**
     * Handles post-registration USN submission for first-year students whose account is USN Pending.
     */
    public Map<String, Object> submitStudentUsnLater(int userId, String submittedUsn) {
        Map<String, Object> resp = new LinkedHashMap<>();
        StudentRegistration reg = collegeStudentDao.findRegistrationByUserId(userId);
        if (reg == null) {
            resp.put("success", false);
            resp.put("error", "Student registration record not found.");
            return resp;
        }

        OfficialCollegeStudent official = collegeStudentDao.findById(reg.getOfficialStudentId());
        if (official == null) {
            resp.put("success", false);
            resp.put("error", "Official student record not found.");
            return resp;
        }

        if ("Verified".equalsIgnoreCase(official.getUsnVerificationStatus()) && official.getUsn() != null) {
            resp.put("success", false);
            resp.put("error", "Your USN (" + official.getUsn() + ") is already verified.");
            return resp;
        }

        String cleanUsn = submittedUsn != null ? submittedUsn.trim().toUpperCase(Locale.ROOT) : "";
        if (!USN_FORMAT.matcher(cleanUsn).matches()) {
            resp.put("success", false);
            resp.put("error", "Invalid USN format. Enter 6 to 20 alphanumeric characters (e.g. 4PM26CS015).");
            return resp;
        }

        if (collegeStudentDao.existsUsnConflict(cleanUsn, official.getId())) {
            resp.put("success", false);
            resp.put("error", "This USN is already assigned to another student record.");
            return resp;
        }

        if (official.getUsn() != null && !official.getUsn().isBlank()) {
            if (!official.getUsn().trim().equalsIgnoreCase(cleanUsn)) {
                resp.put("success", false);
                resp.put("error", "Submitted USN does not match the official USN updated by Transport Admin.");
                return resp;
            }
            collegeStudentDao.verifyAndMarkUsnVerified(official.getId(), cleanUsn);
            resp.put("success", true);
            resp.put("verified", true);
            resp.put("message", "USN " + cleanUsn + " verified against Official Student Records!");
            return resp;
        }

        // Official record doesn't have the USN yet: store pending_usn for Admin verification
        collegeStudentDao.recordPendingUsnSubmission(official.getId(), cleanUsn);
        resp.put("success", true);
        resp.put("verified", false);
        resp.put("message", "USN " + cleanUsn + " submitted for verification. Status will change to Verified once confirmed by Admin.");
        return resp;
    }

    public String validateAdminStudentInput(String fullName, String usn, String department,
                                            String yearOfStudy, String email, String phone, Integer excludeId) {
        if (fullName == null || fullName.trim().length() < 2) return "Full Name is required.";
        if (department == null || department.isBlank()) return "Department is required.";
        if (yearOfStudy == null || yearOfStudy.isBlank()) return "Year of Study is required.";
        if (email == null || !EMAIL_FORMAT.matcher(email.trim()).matches()) return "Valid email address is required.";
        if (normalizePhone(phone).length() < 10) return "Valid 10-digit phone number is required.";

        if (usn != null && !usn.isBlank()) {
            String cleanUsn = usn.trim().toUpperCase(Locale.ROOT);
            if (!USN_FORMAT.matcher(cleanUsn).matches()) {
                return "USN must be 6-20 alphanumeric characters (or leave blank for USN Pending).";
            }
            if (collegeStudentDao.existsUsnConflict(cleanUsn, excludeId)) {
                return "Duplicate USN: " + cleanUsn + " already exists in Official Student Records.";
            }
        }
        if (collegeStudentDao.existsEmailConflict(email.trim(), excludeId)) {
            return "Duplicate Email: " + email.trim() + " already exists in Official Student Records.";
        }
        return null;
    }

    private static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "***";
        int at = email.indexOf('@');
        if (at <= 2) return email.charAt(0) + "***" + email.substring(at);
        return email.substring(0, 2) + "***" + email.substring(at);
    }
}

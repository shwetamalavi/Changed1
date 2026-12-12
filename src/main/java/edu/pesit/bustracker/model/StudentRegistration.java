package edu.pesit.bustracker.model;

import java.time.LocalDateTime;

public class StudentRegistration {
    private Integer id;
    private Integer officialStudentId;
    private Integer userId;
    private Integer studentProfileId;
    private String registeredIdentifier;
    private String studentIdCode;
    private String usn;
    private String pendingUsn;
    private String fullName;
    private String department;
    private String yearOfStudy;
    private String email;
    private String phone;
    private String pickupStop;
    private String usnVerificationStatus;
    private LocalDateTime registeredAt;
    private LocalDateTime usnSubmittedAt;
    private String username;
    private String officialUsn;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getOfficialStudentId() { return officialStudentId; }
    public void setOfficialStudentId(Integer officialStudentId) { this.officialStudentId = officialStudentId; }

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

    public Integer getStudentProfileId() { return studentProfileId; }
    public void setStudentProfileId(Integer studentProfileId) { this.studentProfileId = studentProfileId; }

    public String getRegisteredIdentifier() { return registeredIdentifier; }
    public void setRegisteredIdentifier(String registeredIdentifier) { this.registeredIdentifier = registeredIdentifier; }

    public String getStudentIdCode() { return studentIdCode; }
    public void setStudentIdCode(String studentIdCode) { this.studentIdCode = studentIdCode; }

    public String getUsn() { return usn; }
    public void setUsn(String usn) { this.usn = usn; }

    public String getPendingUsn() { return pendingUsn; }
    public void setPendingUsn(String pendingUsn) { this.pendingUsn = pendingUsn; }

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }

    public String getYearOfStudy() { return yearOfStudy; }
    public void setYearOfStudy(String yearOfStudy) { this.yearOfStudy = yearOfStudy; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getPickupStop() { return pickupStop; }
    public void setPickupStop(String pickupStop) { this.pickupStop = pickupStop; }

    public String getUsnVerificationStatus() { return usnVerificationStatus; }
    public void setUsnVerificationStatus(String usnVerificationStatus) { this.usnVerificationStatus = usnVerificationStatus; }

    public LocalDateTime getRegisteredAt() { return registeredAt; }
    public void setRegisteredAt(LocalDateTime registeredAt) { this.registeredAt = registeredAt; }

    public LocalDateTime getUsnSubmittedAt() { return usnSubmittedAt; }
    public void setUsnSubmittedAt(LocalDateTime usnSubmittedAt) { this.usnSubmittedAt = usnSubmittedAt; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getOfficialUsn() { return officialUsn; }
    public void setOfficialUsn(String officialUsn) { this.officialUsn = officialUsn; }
}

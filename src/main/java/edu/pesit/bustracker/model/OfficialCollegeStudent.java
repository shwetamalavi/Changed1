package edu.pesit.bustracker.model;

import java.time.LocalDateTime;

public class OfficialCollegeStudent {
    private Integer id;
    private String studentId;
    private String usn;
    private String pendingUsn;
    private String fullName;
    private String department;
    private String yearOfStudy;
    private String email;
    private String phone;
    private String pickupStop;
    private String usnVerificationStatus; // "Verified" or "USN Pending"
    private Boolean registrationCompleted = false;
    private String adminVerificationCode;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // Joined registration summary
    private Integer registrationId;
    private String registeredUsername;
    private LocalDateTime registeredAt;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public String getStudentId() { return studentId; }
    public void setStudentId(String studentId) { this.studentId = studentId; }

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

    public Boolean getRegistrationCompleted() { return registrationCompleted; }
    public void setRegistrationCompleted(Boolean registrationCompleted) { this.registrationCompleted = registrationCompleted; }

    public String getAdminVerificationCode() { return adminVerificationCode; }
    public void setAdminVerificationCode(String adminVerificationCode) { this.adminVerificationCode = adminVerificationCode; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public Integer getRegistrationId() { return registrationId; }
    public void setRegistrationId(Integer registrationId) { this.registrationId = registrationId; }

    public String getRegisteredUsername() { return registeredUsername; }
    public void setRegisteredUsername(String registeredUsername) { this.registeredUsername = registeredUsername; }

    public LocalDateTime getRegisteredAt() { return registeredAt; }
    public void setRegisteredAt(LocalDateTime registeredAt) { this.registeredAt = registeredAt; }
}

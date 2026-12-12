package edu.pesit.bustracker.model;

import java.time.LocalDateTime;

public class Student {
    private Integer id;
    private Integer userId;
    private String rollNumber;
    private String department;
    private String phone;
    private String category = "college"; // college, school, pu
    private String gradeOrClass;
    private String section;
    private LocalDateTime createdAt;

    // Joined user details
    private String username;
    private String fullName;
    private String email;
    private Boolean isActive = true;

    public Student() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

    public String getRollNumber() { return rollNumber; }
    public void setRollNumber(String rollNumber) { this.rollNumber = rollNumber; }

    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getGradeOrClass() { return gradeOrClass; }
    public void setGradeOrClass(String gradeOrClass) { this.gradeOrClass = gradeOrClass; }

    public String getSection() { return section; }
    public void setSection(String section) { this.section = section; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public Boolean getIsActive() { return isActive; }
    public void setIsActive(Boolean isActive) { this.isActive = isActive; }
}

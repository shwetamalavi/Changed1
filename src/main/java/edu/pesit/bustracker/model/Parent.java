package edu.pesit.bustracker.model;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class Parent {
    private Integer id;
    private Integer userId;
    private String phone;
    private String address;
    private LocalDateTime createdAt;

    // Joined user details
    private String username;
    private String fullName;
    private String email;
    private Boolean isActive = true;

    // Linked children mappings
    private List<ParentStudentMap> children = new ArrayList<>();

    public Parent() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }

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

    public List<ParentStudentMap> getChildren() { return children; }
    public void setChildren(List<ParentStudentMap> children) { this.children = children; }
}

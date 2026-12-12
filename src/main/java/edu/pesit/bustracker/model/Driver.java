package edu.pesit.bustracker.model;

import java.time.LocalDateTime;

public class Driver {
    private Integer id;
    private Integer userId;
    private String licenseNumber;
    private String phone;
    private Integer experienceYears;
    private String status; // available, on_trip, inactive, on_leave
    private String category = "college"; // college, school, pu
    private LocalDateTime createdAt;

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    // Joined user details
    private String username;
    private String fullName;
    private String email;

    // Assigned Fleet & Route
    private Integer assignedBusId;
    private String assignedBusNumber;
    private String assignedBusName;
    private Integer assignedBusCapacity;
    private Integer assignedRouteId;
    private String assignedRouteName;
    private String assignedStartingPoint;
    private String assignedDestination;
    private String assignedDepartureTime;
    private String assignedArrivalTime;

    public Driver() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getUserId() { return userId; }
    public void setUserId(Integer userId) { this.userId = userId; }

    public String getLicenseNumber() { return licenseNumber; }
    public void setLicenseNumber(String licenseNumber) { this.licenseNumber = licenseNumber; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public Integer getExperienceYears() { return experienceYears; }
    public void setExperienceYears(Integer experienceYears) { this.experienceYears = experienceYears; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public Integer getAssignedBusId() { return assignedBusId; }
    public void setAssignedBusId(Integer assignedBusId) { this.assignedBusId = assignedBusId; }

    public String getAssignedBusNumber() { return assignedBusNumber; }
    public void setAssignedBusNumber(String assignedBusNumber) { this.assignedBusNumber = assignedBusNumber; }

    public String getAssignedBusName() { return assignedBusName; }
    public void setAssignedBusName(String assignedBusName) { this.assignedBusName = assignedBusName; }

    public Integer getAssignedBusCapacity() { return assignedBusCapacity; }
    public void setAssignedBusCapacity(Integer assignedBusCapacity) { this.assignedBusCapacity = assignedBusCapacity; }

    public Integer getAssignedRouteId() { return assignedRouteId; }
    public void setAssignedRouteId(Integer assignedRouteId) { this.assignedRouteId = assignedRouteId; }

    public String getAssignedRouteName() { return assignedRouteName; }
    public void setAssignedRouteName(String assignedRouteName) { this.assignedRouteName = assignedRouteName; }

    public String getAssignedStartingPoint() { return assignedStartingPoint; }
    public void setAssignedStartingPoint(String assignedStartingPoint) { this.assignedStartingPoint = assignedStartingPoint; }

    public String getAssignedDestination() { return assignedDestination; }
    public void setAssignedDestination(String assignedDestination) { this.assignedDestination = assignedDestination; }

    public String getAssignedDepartureTime() { return assignedDepartureTime; }
    public void setAssignedDepartureTime(String assignedDepartureTime) { this.assignedDepartureTime = assignedDepartureTime; }

    public String getAssignedArrivalTime() { return assignedArrivalTime; }
    public void setAssignedArrivalTime(String assignedArrivalTime) { this.assignedArrivalTime = assignedArrivalTime; }
}

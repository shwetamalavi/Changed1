package edu.pesit.bustracker.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class ParentStudentMap {
    private Integer id;
    private Integer parentId;
    private Integer studentId;
    private String relationship = "Parent";
    private Integer assignedBusId;
    private Integer assignedRouteId;
    private Integer pickupStopId;
    private Integer dropStopId;
    private String pickupTime = "07:45 AM";
    private String dropTime = "04:15 PM";
    private LocalDateTime createdAt;

    // Joined student fields
    private String studentName;
    private String studentRollNumber;
    private String studentCategory; // school, pu
    private String studentGrade;
    private String studentSection;
    private String studentPhone;

    // Joined bus & route & stops
    private String busNumber;
    private String busName;
    private String busCategory;
    private String routeName;
    private String pickupStopName;
    private BigDecimal pickupStopLat;
    private BigDecimal pickupStopLon;
    private String dropStopName;
    private BigDecimal dropStopLat;
    private BigDecimal dropStopLon;

    // Active trip telemetry fields
    private Integer activeTripId;
    private String driverName;
    private String driverPhone;
    private Boolean isTripActive = false;

    public ParentStudentMap() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getParentId() { return parentId; }
    public void setParentId(Integer parentId) { this.parentId = parentId; }

    public Integer getStudentId() { return studentId; }
    public void setStudentId(Integer studentId) { this.studentId = studentId; }

    public String getRelationship() { return relationship; }
    public void setRelationship(String relationship) { this.relationship = relationship; }

    public Integer getAssignedBusId() { return assignedBusId; }
    public void setAssignedBusId(Integer assignedBusId) { this.assignedBusId = assignedBusId; }

    public Integer getAssignedRouteId() { return assignedRouteId; }
    public void setAssignedRouteId(Integer assignedRouteId) { this.assignedRouteId = assignedRouteId; }

    public Integer getPickupStopId() { return pickupStopId; }
    public void setPickupStopId(Integer pickupStopId) { this.pickupStopId = pickupStopId; }

    public Integer getDropStopId() { return dropStopId; }
    public void setDropStopId(Integer dropStopId) { this.dropStopId = dropStopId; }

    public String getPickupTime() { return pickupTime; }
    public void setPickupTime(String pickupTime) { this.pickupTime = pickupTime; }

    public String getDropTime() { return dropTime; }
    public void setDropTime(String dropTime) { this.dropTime = dropTime; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public String getStudentName() { return studentName; }
    public void setStudentName(String studentName) { this.studentName = studentName; }

    public String getStudentRollNumber() { return studentRollNumber; }
    public void setStudentRollNumber(String studentRollNumber) { this.studentRollNumber = studentRollNumber; }

    public String getStudentCategory() { return studentCategory; }
    public void setStudentCategory(String studentCategory) { this.studentCategory = studentCategory; }

    public String getStudentGrade() { return studentGrade; }
    public void setStudentGrade(String studentGrade) { this.studentGrade = studentGrade; }

    public String getStudentSection() { return studentSection; }
    public void setStudentSection(String studentSection) { this.studentSection = studentSection; }

    public String getStudentPhone() { return studentPhone; }
    public void setStudentPhone(String studentPhone) { this.studentPhone = studentPhone; }

    public String getBusNumber() { return busNumber; }
    public void setBusNumber(String busNumber) { this.busNumber = busNumber; }

    public String getBusName() { return busName; }
    public void setBusName(String busName) { this.busName = busName; }

    public String getBusCategory() { return busCategory; }
    public void setBusCategory(String busCategory) { this.busCategory = busCategory; }

    public String getRouteName() { return routeName; }
    public void setRouteName(String routeName) { this.routeName = routeName; }

    public String getPickupStopName() { return pickupStopName; }
    public void setPickupStopName(String pickupStopName) { this.pickupStopName = pickupStopName; }

    public BigDecimal getPickupStopLat() { return pickupStopLat; }
    public void setPickupStopLat(BigDecimal pickupStopLat) { this.pickupStopLat = pickupStopLat; }

    public BigDecimal getPickupStopLon() { return pickupStopLon; }
    public void setPickupStopLon(BigDecimal pickupStopLon) { this.pickupStopLon = pickupStopLon; }

    public String getDropStopName() { return dropStopName; }
    public void setDropStopName(String dropStopName) { this.dropStopName = dropStopName; }

    public BigDecimal getDropStopLat() { return dropStopLat; }
    public void setDropStopLat(BigDecimal dropStopLat) { this.dropStopLat = dropStopLat; }

    public BigDecimal getDropStopLon() { return dropStopLon; }
    public void setDropStopLon(BigDecimal dropStopLon) { this.dropStopLon = dropStopLon; }

    public Integer getActiveTripId() { return activeTripId; }
    public void setActiveTripId(Integer activeTripId) { this.activeTripId = activeTripId; }

    public String getDriverName() { return driverName; }
    public void setDriverName(String driverName) { this.driverName = driverName; }

    public String getDriverPhone() { return driverPhone; }
    public void setDriverPhone(String driverPhone) { this.driverPhone = driverPhone; }

    public Boolean getIsTripActive() { return isTripActive; }
    public void setIsTripActive(Boolean tripActive) { isTripActive = tripActive; }
}

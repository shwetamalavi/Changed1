package edu.pesit.bustracker.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class Route {
    private Integer id;
    private String routeName;
    private String source;
    private String destination;
    private String startingPoint;
    private String departureTime = "08:00 AM";
    private String estimatedArrivalTime = "09:00 AM";
    private String status = "active";
    private Integer assignedBusId;
    private String assignedBusNumber;
    private String assignedBusName;
    private Integer assignedBusCapacity;
    private String assignedBusStatus;
    private Integer assignedDriverId;
    private String assignedDriverName;
    private String assignedDriverPhone;
    private String assignedDriverStatus;
    private String description;
    private BigDecimal totalDistanceKm;
    private BigDecimal startLat;
    private BigDecimal startLon;
    private BigDecimal destLat;
    private BigDecimal destLon;
    private String category = "college"; // college, school, pu
    private String originalRouteGeometry; // JSON [[lat,lon],...] of master road path
    private LocalDateTime createdAt;

    private List<BusStop> stops = new ArrayList<>();

    public Route() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public String getRouteName() { return routeName; }
    public void setRouteName(String routeName) { this.routeName = routeName; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getDestination() { return destination; }
    public void setDestination(String destination) { this.destination = destination; }

    public String getStartingPoint() {
        return startingPoint != null && !startingPoint.isBlank() ? startingPoint : source;
    }
    public void setStartingPoint(String startingPoint) { this.startingPoint = startingPoint; }

    public String getDepartureTime() { return departureTime; }
    public void setDepartureTime(String departureTime) { this.departureTime = departureTime; }

    public String getEstimatedArrivalTime() { return estimatedArrivalTime; }
    public void setEstimatedArrivalTime(String estimatedArrivalTime) { this.estimatedArrivalTime = estimatedArrivalTime; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Integer getAssignedBusId() { return assignedBusId; }
    public void setAssignedBusId(Integer assignedBusId) { this.assignedBusId = assignedBusId; }

    public String getAssignedBusNumber() { return assignedBusNumber; }
    public void setAssignedBusNumber(String assignedBusNumber) { this.assignedBusNumber = assignedBusNumber; }

    public String getAssignedBusName() { return assignedBusName; }
    public void setAssignedBusName(String assignedBusName) { this.assignedBusName = assignedBusName; }

    public Integer getAssignedBusCapacity() { return assignedBusCapacity; }
    public void setAssignedBusCapacity(Integer assignedBusCapacity) { this.assignedBusCapacity = assignedBusCapacity; }

    public String getAssignedBusStatus() { return assignedBusStatus; }
    public void setAssignedBusStatus(String assignedBusStatus) { this.assignedBusStatus = assignedBusStatus; }

    public Integer getAssignedDriverId() { return assignedDriverId; }
    public void setAssignedDriverId(Integer assignedDriverId) { this.assignedDriverId = assignedDriverId; }

    public String getAssignedDriverName() { return assignedDriverName; }
    public void setAssignedDriverName(String assignedDriverName) { this.assignedDriverName = assignedDriverName; }

    public String getAssignedDriverPhone() { return assignedDriverPhone; }
    public void setAssignedDriverPhone(String assignedDriverPhone) { this.assignedDriverPhone = assignedDriverPhone; }

    public String getAssignedDriverStatus() { return assignedDriverStatus; }
    public void setAssignedDriverStatus(String assignedDriverStatus) { this.assignedDriverStatus = assignedDriverStatus; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public BigDecimal getTotalDistanceKm() { return totalDistanceKm; }
    public void setTotalDistanceKm(BigDecimal totalDistanceKm) { this.totalDistanceKm = totalDistanceKm; }

    public BigDecimal getStartLat() { return startLat; }
    public void setStartLat(BigDecimal startLat) { this.startLat = startLat; }

    public BigDecimal getStartLon() { return startLon; }
    public void setStartLon(BigDecimal startLon) { this.startLon = startLon; }

    public BigDecimal getDestLat() { return destLat; }
    public void setDestLat(BigDecimal destLat) { this.destLat = destLat; }

    public BigDecimal getDestLon() { return destLon; }
    public void setDestLon(BigDecimal destLon) { this.destLon = destLon; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getOriginalRouteGeometry() { return originalRouteGeometry; }
    public void setOriginalRouteGeometry(String originalRouteGeometry) { this.originalRouteGeometry = originalRouteGeometry; }
    public String getOriginal_route_geometry() { return originalRouteGeometry; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public List<BusStop> getStops() { return stops; }
    public void setStops(List<BusStop> stops) { this.stops = stops; }
}

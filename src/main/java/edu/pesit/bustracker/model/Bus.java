package edu.pesit.bustracker.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class Bus {
    private Integer id;
    private String busNumber;
    private String busName;
    private Integer capacity;
    private String status; // active, inactive, maintenance
    private String category = "college"; // college, school, pu
    private LocalDateTime createdAt;

    // Assigned Route field
    private Integer assignedRouteId;
    private String assignedRouteName;

    // Active trip transient fields
    private Integer activeTripId;
    private Integer activeDriverId;
    private Integer activeRouteId;
    private String activeRouteName;
    private String activeDriverName;
    private String activeDriverPhone;

    // Live GPS freshness transient fields (computed per active trip)
    private Boolean hasLiveGps = false;
    private Boolean gpsStale = true;
    private Long lastGpsTimestampMs;
    private Long gpsAgeSeconds;
    private BigDecimal latitude;
    private BigDecimal longitude;
    private BigDecimal speed;
    private BigDecimal accuracy;
    private BigDecimal heading;
    private String timeAgo;

    public Bus() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public String getBusNumber() { return busNumber; }
    public void setBusNumber(String busNumber) { this.busNumber = busNumber; }

    public String getBusName() { return busName; }
    public void setBusName(String busName) { this.busName = busName; }

    public Integer getCapacity() { return capacity; }
    public void setCapacity(Integer capacity) { this.capacity = capacity; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public Integer getAssignedRouteId() { return assignedRouteId; }
    public void setAssignedRouteId(Integer assignedRouteId) { this.assignedRouteId = assignedRouteId; }

    public String getAssignedRouteName() { return assignedRouteName; }
    public void setAssignedRouteName(String assignedRouteName) { this.assignedRouteName = assignedRouteName; }

    public Integer getActiveTripId() { return activeTripId; }
    public void setActiveTripId(Integer activeTripId) { this.activeTripId = activeTripId; }

    public Integer getActiveDriverId() { return activeDriverId; }
    public void setActiveDriverId(Integer activeDriverId) { this.activeDriverId = activeDriverId; }

    public Integer getActiveRouteId() { return activeRouteId; }
    public void setActiveRouteId(Integer activeRouteId) { this.activeRouteId = activeRouteId; }

    public String getActiveRouteName() { return activeRouteName; }
    public void setActiveRouteName(String activeRouteName) { this.activeRouteName = activeRouteName; }

    public String getActiveDriverName() { return activeDriverName; }
    public void setActiveDriverName(String activeDriverName) { this.activeDriverName = activeDriverName; }

    public String getActiveDriverPhone() { return activeDriverPhone; }
    public void setActiveDriverPhone(String activeDriverPhone) { this.activeDriverPhone = activeDriverPhone; }

    public Boolean getHasLiveGps() { return hasLiveGps; }
    public void setHasLiveGps(Boolean hasLiveGps) { this.hasLiveGps = hasLiveGps; }

    public Boolean getGpsStale() { return gpsStale; }
    public void setGpsStale(Boolean gpsStale) { this.gpsStale = gpsStale; }

    public Long getLastGpsTimestampMs() { return lastGpsTimestampMs; }
    public void setLastGpsTimestampMs(Long lastGpsTimestampMs) { this.lastGpsTimestampMs = lastGpsTimestampMs; }

    public Long getGpsAgeSeconds() { return gpsAgeSeconds; }
    public void setGpsAgeSeconds(Long gpsAgeSeconds) { this.gpsAgeSeconds = gpsAgeSeconds; }

    public BigDecimal getLatitude() { return latitude; }
    public void setLatitude(BigDecimal latitude) { this.latitude = latitude; }

    public BigDecimal getLongitude() { return longitude; }
    public void setLongitude(BigDecimal longitude) { this.longitude = longitude; }

    public BigDecimal getSpeed() { return speed; }
    public void setSpeed(BigDecimal speed) { this.speed = speed; }

    public BigDecimal getAccuracy() { return accuracy; }
    public void setAccuracy(BigDecimal accuracy) { this.accuracy = accuracy; }

    public BigDecimal getHeading() { return heading; }
    public void setHeading(BigDecimal heading) { this.heading = heading; }

    public String getTimeAgo() { return timeAgo; }
    public void setTimeAgo(String timeAgo) { this.timeAgo = timeAgo; }
}

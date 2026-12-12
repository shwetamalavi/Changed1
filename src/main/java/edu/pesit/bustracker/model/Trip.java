package edu.pesit.bustracker.model;

import java.time.LocalDateTime;

public class Trip {
    private Integer id;
    private Integer busId;
    private Integer driverId;
    private Integer routeId;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private String status; // active, completed, cancelled
    private String notes;
    private String broadcasterSessionId;
    private String activeRouteGeometry;
    private Integer routeVersion = 1;
    private String routeDeviationStatus = "ON_ROUTE";
    private Integer consecutiveOffRoute = 0;
    private Integer consecutiveOnRoute = 0;
    private Integer nextRequiredStopId;
    private LocalDateTime lastGpsUpdate;
    private LocalDateTime reroutedAt;
    private String rerouteReason;

    // Joined descriptive fields
    private String busNumber;
    private String busName;
    private String driverName;
    private String driverPhone;
    private String routeName;
    private String source;
    private String destination;

    public Trip() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getBusId() { return busId; }
    public void setBusId(Integer busId) { this.busId = busId; }

    public Integer getDriverId() { return driverId; }
    public void setDriverId(Integer driverId) { this.driverId = driverId; }

    public Integer getRouteId() { return routeId; }
    public void setRouteId(Integer routeId) { this.routeId = routeId; }

    public LocalDateTime getStartTime() { return startTime; }
    public void setStartTime(LocalDateTime startTime) { this.startTime = startTime; }

    public LocalDateTime getEndTime() { return endTime; }
    public void setEndTime(LocalDateTime endTime) { this.endTime = endTime; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getBroadcasterSessionId() { return broadcasterSessionId; }
    public void setBroadcasterSessionId(String broadcasterSessionId) { this.broadcasterSessionId = broadcasterSessionId; }

    public String getActiveRouteGeometry() { return activeRouteGeometry; }
    public void setActiveRouteGeometry(String activeRouteGeometry) { this.activeRouteGeometry = activeRouteGeometry; }

    public Integer getRouteVersion() { return routeVersion != null ? routeVersion : 1; }
    public void setRouteVersion(Integer routeVersion) { this.routeVersion = routeVersion; }

    public String getRouteDeviationStatus() { return routeDeviationStatus != null ? routeDeviationStatus : "ON_ROUTE"; }
    public void setRouteDeviationStatus(String routeDeviationStatus) { this.routeDeviationStatus = routeDeviationStatus; }

    public Integer getConsecutiveOffRoute() { return consecutiveOffRoute != null ? consecutiveOffRoute : 0; }
    public void setConsecutiveOffRoute(Integer consecutiveOffRoute) { this.consecutiveOffRoute = consecutiveOffRoute; }

    public Integer getConsecutiveOnRoute() { return consecutiveOnRoute != null ? consecutiveOnRoute : 0; }
    public void setConsecutiveOnRoute(Integer consecutiveOnRoute) { this.consecutiveOnRoute = consecutiveOnRoute; }

    public Integer getNextRequiredStopId() { return nextRequiredStopId; }
    public void setNextRequiredStopId(Integer nextRequiredStopId) { this.nextRequiredStopId = nextRequiredStopId; }

    public LocalDateTime getLastGpsUpdate() { return lastGpsUpdate; }
    public void setLastGpsUpdate(LocalDateTime lastGpsUpdate) { this.lastGpsUpdate = lastGpsUpdate; }

    public LocalDateTime getReroutedAt() { return reroutedAt; }
    public void setReroutedAt(LocalDateTime reroutedAt) { this.reroutedAt = reroutedAt; }

    public String getRerouteReason() { return rerouteReason; }
    public void setRerouteReason(String rerouteReason) { this.rerouteReason = rerouteReason; }

    public String getBusNumber() { return busNumber; }
    public void setBusNumber(String busNumber) { this.busNumber = busNumber; }

    public String getBusName() { return busName; }
    public void setBusName(String busName) { this.busName = busName; }

    public String getDriverName() { return driverName; }
    public void setDriverName(String driverName) { this.driverName = driverName; }

    public String getDriverPhone() { return driverPhone; }
    public void setDriverPhone(String driverPhone) { this.driverPhone = driverPhone; }

    public String getRouteName() { return routeName; }
    public void setRouteName(String routeName) { this.routeName = routeName; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getDestination() { return destination; }
    public void setDestination(String destination) { this.destination = destination; }

    // Snake_case aliases for JavaScript frontend compatibility
    public Integer getBus_id() { return busId; }
    public Integer getDriver_id() { return driverId; }
    public Integer getRoute_id() { return routeId; }
    public String getBus_number() { return busNumber; }
    public String getBus_name() { return busName; }
    public String getDriver_name() { return driverName; }
    public String getDriver_phone() { return driverPhone; }
    public String getRoute_name() { return routeName; }
    public String getBroadcaster_session_id() { return broadcasterSessionId; }
}

package edu.pesit.bustracker.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class BusStop {
    private Integer id;
    private Integer routeId;
    private String stopName;
    private BigDecimal latitude;
    private BigDecimal longitude;
    private Integer stopOrder;
    private String scheduledTime;
    private LocalDateTime createdAt;

    public BusStop() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }

    public Integer getRouteId() { return routeId; }
    public void setRouteId(Integer routeId) { this.routeId = routeId; }

    public String getStopName() { return stopName; }
    public void setStopName(String stopName) { this.stopName = stopName; }

    public BigDecimal getLatitude() { return latitude; }
    public void setLatitude(BigDecimal latitude) { this.latitude = latitude; }

    public BigDecimal getLongitude() { return longitude; }
    public void setLongitude(BigDecimal longitude) { this.longitude = longitude; }

    public Integer getStopOrder() { return stopOrder; }
    public void setStopOrder(Integer stopOrder) { this.stopOrder = stopOrder; }

    public String getScheduledTime() { return scheduledTime; }
    public void setScheduledTime(String scheduledTime) { this.scheduledTime = scheduledTime; }
    public String getScheduled_time() { return scheduledTime; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    // Snake_case aliases for JavaScript frontend compatibility
    public String getStop_name() { return stopName; }
    public Integer getStop_order() { return stopOrder; }
    public Integer getRoute_id() { return routeId; }
}

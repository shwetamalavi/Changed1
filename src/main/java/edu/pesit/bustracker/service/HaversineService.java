package edu.pesit.bustracker.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Service
public class HaversineService {

    @Value("${app.default-average-speed-kmh:30.0}")
    private double defaultAverageSpeedKmh;

    @Value("${app.location-expiry-minutes:5}")
    private int locationExpiryMinutes;

    // Earth radius in kilometers
    private static final double EARTH_RADIUS_KM = 6371.0088;

    /**
     * Calculate Great Circle Distance between two GPS points using the Haversine formula.
     * Formula:
     *   a = sin²(Δφ/2) + cos(φ1) * cos(φ2) * sin²(Δλ/2)
     *   c = 2 * atan2(√a, √(1−a))
     *   d = R * c
     */
    public double calculateDistance(double lat1, double lon1, double lat2, double lon2) {
        double phi1 = Math.toRadians(lat1);
        double phi2 = Math.toRadians(lat2);
        double deltaPhi = Math.toRadians(lat2 - lat1);
        double deltaLambda = Math.toRadians(lon2 - lon1);

        double a = Math.sin(deltaPhi / 2.0) * Math.sin(deltaPhi / 2.0)
                + Math.cos(phi1) * Math.cos(phi2)
                * Math.sin(deltaLambda / 2.0) * Math.sin(deltaLambda / 2.0);

        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
        double distance = EARTH_RADIUS_KM * c;

        // Round to 2 decimal places
        return BigDecimal.valueOf(distance).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * Calculate Approximate ETA based on Distance and configurable average speed.
     * ETA = (Distance in km / Speed in km/h) * 60 minutes
     */
    public Map<String, Object> calculateEta(double distanceKm, Double speedKmh) {
        Map<String, Object> result = new HashMap<>();

        if (speedKmh == null || speedKmh <= 5.0) {
            speedKmh = defaultAverageSpeedKmh;
        }

        // Within 100 meters, bus is considered arrived
        if (distanceKm <= 0.1) {
            result.put("minutes", 0);
            result.put("eta_text", "Arrived at stop");
            result.put("is_arrived", true);
            return result;
        }

        double timeHours = distanceKm / speedKmh;
        int totalMinutes = (int) Math.max(1, Math.round(timeHours * 60.0));

        String etaText;
        if (totalMinutes < 60) {
            etaText = totalMinutes + " min" + (totalMinutes == 1 ? "" : "s");
        } else {
            int hours = totalMinutes / 60;
            int mins = totalMinutes % 60;
            etaText = hours + " hr " + mins + " min" + (mins == 1 ? "" : "s");
        }

        result.put("minutes", totalMinutes);
        result.put("eta_text", etaText);
        result.put("is_arrived", false);
        return result;
    }

    /**
     * Format a timestamp into human-readable relative time (e.g., "12 seconds ago", "3 minutes ago").
     */
    public String formatTimeAgo(LocalDateTime timestamp) {
        if (timestamp == null) {
            return "never";
        }

        LocalDateTime now = LocalDateTime.now();
        Duration duration = Duration.between(timestamp, now);
        long seconds = Math.abs(duration.getSeconds());

        if (seconds < 10) {
            return "just now";
        } else if (seconds < 60) {
            return seconds + " seconds ago";
        }

        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + " minute" + (minutes == 1 ? "" : "s") + " ago";
        }

        long hours = minutes / 60;
        if (hours < 24) {
            return hours + " hour" + (hours == 1 ? "" : "s") + " ago";
        }

        long days = hours / 24;
        return days + " day" + (days == 1 ? "" : "s") + " ago";
    }

    /**
     * Check whether GPS telemetry point is considered stale.
     */
    public boolean isLocationStale(LocalDateTime timestamp) {
        if (timestamp == null) return true;
        Duration duration = Duration.between(timestamp, LocalDateTime.now());
        return Math.abs(duration.getSeconds()) > (locationExpiryMinutes * 60L);
    }
}

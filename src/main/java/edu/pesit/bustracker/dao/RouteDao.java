package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.BusStop;
import edu.pesit.bustracker.model.Route;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;

@Repository
public class RouteDao {

    private final JdbcTemplate jdbcTemplate;

    public RouteDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<Route> routeRowMapper = (rs, rowNum) -> {
        Route r = new Route();
        r.setId(rs.getInt("id"));
        r.setRouteName(rs.getString("route_name"));
        r.setSource(rs.getString("source"));
        r.setDestination(rs.getString("destination"));
        try {
            String sp = rs.getString("starting_point");
            r.setStartingPoint(sp != null && !sp.isBlank() ? sp : rs.getString("source"));
        } catch (Exception ignored) {
            r.setStartingPoint(rs.getString("source"));
        }
        try {
            String dt = rs.getString("departure_time");
            if (dt != null && !dt.isBlank()) r.setDepartureTime(dt);
        } catch (Exception ignored) {}
        try {
            String at = rs.getString("estimated_arrival_time");
            if (at != null && !at.isBlank()) r.setEstimatedArrivalTime(at);
        } catch (Exception ignored) {}
        try {
            String st = rs.getString("status");
            if (st != null && !st.isBlank()) r.setStatus(st);
        } catch (Exception ignored) {}
        try {
            int bId = rs.getInt("assigned_bus_id");
            if (!rs.wasNull()) r.setAssignedBusId(bId);
        } catch (Exception ignored) {}
        try {
            int dId = rs.getInt("assigned_driver_id");
            if (!rs.wasNull()) r.setAssignedDriverId(dId);
        } catch (Exception ignored) {}
        try {
            String bNum = rs.getString("assigned_bus_number");
            if (bNum != null) r.setAssignedBusNumber(bNum);
        } catch (Exception ignored) {}
        try {
            String bName = rs.getString("assigned_bus_name");
            if (bName != null) r.setAssignedBusName(bName);
        } catch (Exception ignored) {}
        try {
            int bCap = rs.getInt("assigned_bus_capacity");
            if (!rs.wasNull()) r.setAssignedBusCapacity(bCap);
        } catch (Exception ignored) {}
        try {
            String bSt = rs.getString("assigned_bus_status");
            if (bSt != null) r.setAssignedBusStatus(bSt);
        } catch (Exception ignored) {}
        try {
            String dName = rs.getString("assigned_driver_name");
            if (dName != null) r.setAssignedDriverName(dName);
        } catch (Exception ignored) {}
        try {
            String dPhone = rs.getString("assigned_driver_phone");
            if (dPhone != null) r.setAssignedDriverPhone(dPhone);
        } catch (Exception ignored) {}
        try {
            String dSt = rs.getString("assigned_driver_status");
            if (dSt != null) r.setAssignedDriverStatus(dSt);
        } catch (Exception ignored) {}
        try {
            r.setStartLat(rs.getBigDecimal("start_latitude"));
            r.setStartLon(rs.getBigDecimal("start_longitude"));
            r.setDestLat(rs.getBigDecimal("destination_latitude"));
            r.setDestLon(rs.getBigDecimal("destination_longitude"));
        } catch (Exception ignored) {}
        r.setDescription(rs.getString("description"));
        r.setTotalDistanceKm(rs.getBigDecimal("total_distance_km"));
        try {
            String cat = rs.getString("category");
            if (cat != null) r.setCategory(cat);
        } catch (Exception ignored) {}
        try {
            r.setOriginalRouteGeometry(rs.getString("original_route_geometry"));
        } catch (Exception ignored) {}
        if (rs.getTimestamp("created_at") != null) {
            r.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        }
        return r;
    };

    private static final String BASE_ROUTE_QUERY = """
        SELECT r.*,
               b.bus_number AS assigned_bus_number,
               b.bus_name AS assigned_bus_name,
               b.capacity AS assigned_bus_capacity,
               b.status AS assigned_bus_status,
               u.full_name AS assigned_driver_name,
               d.phone AS assigned_driver_phone,
               d.status AS assigned_driver_status
        FROM routes r
        LEFT JOIN buses b ON r.assigned_bus_id = b.id
        LEFT JOIN drivers d ON r.assigned_driver_id = d.id
        LEFT JOIN users u ON d.user_id = u.id
    """;

    private final RowMapper<BusStop> stopRowMapper = (rs, rowNum) -> {
        BusStop s = new BusStop();
        s.setId(rs.getInt("id"));
        s.setRouteId(rs.getInt("route_id"));
        s.setStopName(rs.getString("stop_name"));
        s.setLatitude(rs.getBigDecimal("latitude"));
        s.setLongitude(rs.getBigDecimal("longitude"));
        s.setStopOrder(rs.getInt("stop_order"));
        try { s.setScheduledTime(rs.getString("scheduled_time")); } catch (Exception ignored) {}
        if (rs.getTimestamp("created_at") != null) {
            s.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        }
        return s;
    };

    public List<Route> findAllRoutes() {
        String sql = BASE_ROUTE_QUERY + " ORDER BY r.id ASC";
        List<Route> routes = jdbcTemplate.query(sql, routeRowMapper);
        for (Route r : routes) {
            r.setStops(findStopsByRouteId(r.getId()));
        }
        return routes;
    }

    public List<Route> findActiveRoutes() {
        String sql = BASE_ROUTE_QUERY + " WHERE r.status = 'active' ORDER BY r.id ASC";
        List<Route> routes = jdbcTemplate.query(sql, routeRowMapper);
        for (Route r : routes) {
            r.setStops(findStopsByRouteId(r.getId()));
        }
        return routes;
    }

    public Route findById(Integer id) {
        String sql = BASE_ROUTE_QUERY + " WHERE r.id = ?";
        try {
            Route r = jdbcTemplate.queryForObject(sql, routeRowMapper, id);
            if (r != null) {
                r.setStops(findStopsByRouteId(r.getId()));
            }
            return r;
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public void updateOriginalRouteGeometry(int routeId, String geometryJson) {
        try {
            jdbcTemplate.update("UPDATE routes SET original_route_geometry = ? WHERE id = ?", geometryJson, routeId);
        } catch (Exception ignored) {}
    }

    public void createRoute(String routeName, String source, String destination, String description, BigDecimal distanceKm) {
        createRoute(routeName, source, destination, "08:00 AM", "09:00 AM", "active", null, null, description, distanceKm, "college");
    }

    public void createRoute(String routeName, String source, String destination, String description, BigDecimal distanceKm, String category) {
        createRoute(routeName, source, destination, "08:00 AM", "09:00 AM", "active", null, null, description, distanceKm, category);
    }

    public int createRoute(String routeName, String startingPoint, String destination,
                           String departureTime, String estimatedArrivalTime, String status,
                           Integer assignedBusId, Integer assignedDriverId,
                           String description, BigDecimal distanceKm, String category) {
        String sql = """
            INSERT INTO routes (route_name, source, starting_point, destination, departure_time,
                                estimated_arrival_time, status, assigned_bus_id, assigned_driver_id,
                                description, total_distance_km, category)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
        org.springframework.jdbc.support.KeyHolder keyHolder = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            var ps = con.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, routeName);
            ps.setString(2, startingPoint);
            ps.setString(3, startingPoint);
            ps.setString(4, destination);
            ps.setString(5, departureTime != null && !departureTime.isBlank() ? departureTime : "08:00 AM");
            ps.setString(6, estimatedArrivalTime != null && !estimatedArrivalTime.isBlank() ? estimatedArrivalTime : "09:00 AM");
            ps.setString(7, status != null && !status.isBlank() ? status : "active");
            if (assignedBusId != null) ps.setInt(8, assignedBusId); else ps.setNull(8, java.sql.Types.INTEGER);
            if (assignedDriverId != null) ps.setInt(9, assignedDriverId); else ps.setNull(9, java.sql.Types.INTEGER);
            ps.setString(10, description);
            ps.setBigDecimal(11, distanceKm != null ? distanceKm : BigDecimal.ZERO);
            ps.setString(12, category != null ? category.toLowerCase() : "college");
            return ps;
        }, keyHolder);

        Number k = keyHolder.getKey();
        int routeId = k != null ? k.intValue() : 0;

        syncRouteAssignments(routeId, assignedBusId, assignedDriverId);
        return routeId;
    }

    public void updateRoute(int id, String routeName, String source, String destination, String description, BigDecimal distanceKm) {
        updateRoute(id, routeName, source, destination, "08:00 AM", "09:00 AM", "active", null, null, description, distanceKm, "college");
    }

    public void updateRoute(int id, String routeName, String source, String destination, String description, BigDecimal distanceKm, String category) {
        updateRoute(id, routeName, source, destination, "08:00 AM", "09:00 AM", "active", null, null, description, distanceKm, category);
    }

    public void updateRoute(int id, String routeName, String startingPoint, String destination,
                            String departureTime, String estimatedArrivalTime, String status,
                            Integer assignedBusId, Integer assignedDriverId,
                            String description, BigDecimal distanceKm, String category) {
        String sql = """
            UPDATE routes
            SET route_name = ?, source = ?, starting_point = ?, destination = ?,
                departure_time = ?, estimated_arrival_time = ?, status = ?,
                assigned_bus_id = ?, assigned_driver_id = ?, description = ?,
                total_distance_km = ?, category = ?
            WHERE id = ?
        """;
        jdbcTemplate.update(sql,
            routeName, startingPoint, startingPoint, destination,
            departureTime != null && !departureTime.isBlank() ? departureTime : "08:00 AM",
            estimatedArrivalTime != null && !estimatedArrivalTime.isBlank() ? estimatedArrivalTime : "09:00 AM",
            status != null && !status.isBlank() ? status : "active",
            assignedBusId, assignedDriverId,
            description, distanceKm != null ? distanceKm : BigDecimal.ZERO,
            category != null ? category.toLowerCase() : "college",
            id
        );

        syncRouteAssignments(id, assignedBusId, assignedDriverId);
    }

    public void updateRouteEndpointsCoordinates(int routeId, BigDecimal startLat, BigDecimal startLon,
                                                BigDecimal destLat, BigDecimal destLon) {
        if (routeId <= 0) return;
        try {
            jdbcTemplate.update(
                "UPDATE routes SET start_latitude = COALESCE(?, start_latitude), start_longitude = COALESCE(?, start_longitude), "
                        + "destination_latitude = COALESCE(?, destination_latitude), destination_longitude = COALESCE(?, destination_longitude) WHERE id = ?",
                startLat, startLon, destLat, destLon, routeId
            );
        } catch (Exception ignored) {
            // Safe fallback if endpoint coordinate columns haven't been seeded yet
        }
    }

    public void syncRouteAssignments(int routeId, Integer busId, Integer driverId) {
        // Clear previous associations pointing to this route
        jdbcTemplate.update("UPDATE buses SET assigned_route_id = NULL WHERE assigned_route_id = ?", routeId);
        jdbcTemplate.update("UPDATE drivers SET assigned_route_id = NULL, assigned_bus_id = NULL WHERE assigned_route_id = ?", routeId);

        if (busId != null && busId > 0) {
            // Ensure no other route still claims this bus
            jdbcTemplate.update("UPDATE routes SET assigned_bus_id = NULL WHERE assigned_bus_id = ? AND id <> ?", busId, routeId);
            jdbcTemplate.update("UPDATE drivers SET assigned_bus_id = NULL WHERE assigned_bus_id = ?", busId);
            jdbcTemplate.update("UPDATE buses SET assigned_route_id = ? WHERE id = ?", routeId, busId);
        }
        if (driverId != null && driverId > 0) {
            // Ensure no other route still claims this driver
            jdbcTemplate.update("UPDATE routes SET assigned_driver_id = NULL WHERE assigned_driver_id = ? AND id <> ?", driverId, routeId);
            jdbcTemplate.update("UPDATE drivers SET assigned_route_id = ?, assigned_bus_id = ? WHERE id = ?",
                routeId, (busId != null && busId > 0 ? busId : null), driverId);
        }
    }

    public void toggleRouteStatus(int id) {
        jdbcTemplate.update("UPDATE routes SET status = CASE WHEN status = 'active' THEN 'inactive' ELSE 'active' END WHERE id = ?", id);
    }

    public List<Route> findRoutesForSchoolAndPu() {
        List<Route> routes = jdbcTemplate.query(BASE_ROUTE_QUERY + " WHERE r.category IN ('school', 'pu') ORDER BY r.id ASC", routeRowMapper);
        for (Route r : routes) {
            r.setStops(findStopsByRouteId(r.getId()));
        }
        return routes;
    }

    public int countSchoolAndPuRoutes() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM routes WHERE category IN ('school', 'pu')", Integer.class);
        return count != null ? count : 0;
    }

    public void deleteRoute(int id) {
        jdbcTemplate.update("UPDATE buses SET assigned_route_id = NULL WHERE assigned_route_id = ?", id);
        jdbcTemplate.update("UPDATE drivers SET assigned_route_id = NULL, assigned_bus_id = NULL WHERE assigned_route_id = ?", id);
        jdbcTemplate.update("DELETE FROM bus_stops WHERE route_id = ?", id);
        jdbcTemplate.update("DELETE FROM routes WHERE id = ?", id);
    }

    public List<BusStop> findStopsByRouteId(int routeId) {
        String sql = "SELECT * FROM bus_stops WHERE route_id = ? ORDER BY stop_order ASC";
        return jdbcTemplate.query(sql, stopRowMapper, routeId);
    }

    public BusStop findStopById(int stopId) {
        String sql = "SELECT * FROM bus_stops WHERE id = ?";
        try {
            return jdbcTemplate.queryForObject(sql, stopRowMapper, stopId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public Integer findOrCreateCatalogStop(String stopName, BigDecimal lat, BigDecimal lon) {
        if (stopName == null || stopName.isBlank()) return null;
        String cleanName = stopName.trim();
        String norm = cleanName.toLowerCase();
        try {
            List<Integer> existing = jdbcTemplate.query(
                "SELECT id FROM master_stops WHERE normalized_name = ? LIMIT 1",
                (rs, rowNum) -> rs.getInt("id"),
                norm
            );
            if (!existing.isEmpty()) {
                return existing.get(0);
            }
            org.springframework.jdbc.support.KeyHolder keyHolder = new org.springframework.jdbc.support.GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                var ps = con.prepareStatement(
                    "INSERT INTO master_stops (stop_name, normalized_name, latitude, longitude) VALUES (?, ?, ?, ?)",
                    java.sql.Statement.RETURN_GENERATED_KEYS
                );
                ps.setString(1, cleanName);
                ps.setString(2, norm);
                ps.setBigDecimal(3, lat);
                ps.setBigDecimal(4, lon);
                return ps;
            }, keyHolder);
            Number k = keyHolder.getKey();
            return k != null ? k.intValue() : null;
        } catch (Exception e) {
            return null;
        }
    }

    public List<java.util.Map<String, Object>> searchCatalogStops(String query) {
        String q = (query == null) ? "" : query.trim().toLowerCase();
        String sql = """
            SELECT ms.id, ms.stop_name, ms.latitude, ms.longitude,
                   (SELECT COUNT(*) FROM bus_stops bs WHERE bs.catalog_stop_id = ms.id) AS usage_count
            FROM master_stops ms
            WHERE (? = '' OR ms.normalized_name LIKE ?)
            ORDER BY CASE WHEN ms.normalized_name LIKE ? THEN 0 ELSE 1 END, usage_count DESC, ms.stop_name ASC
            LIMIT 100
        """;
        return jdbcTemplate.queryForList(sql, q, "%" + q + "%", q + "%");
    }

    public boolean routeNameExists(String routeName) {
        if (routeName == null || routeName.isBlank()) return false;
        Integer cnt = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM routes WHERE LOWER(TRIM(route_name)) = ?",
            Integer.class, routeName.trim().toLowerCase()
        );
        return cnt != null && cnt > 0;
    }

    public String makeUniqueRouteName(String baseName) {
        String clean = (baseName != null && !baseName.isBlank()) ? baseName.trim() : "Custom Route";
        if (!routeNameExists(clean)) return clean;
        for (int i = 2; i <= 100; i++) {
            String candidate = clean + " (" + i + ")";
            if (!routeNameExists(candidate)) return candidate;
        }
        return clean + " (" + System.currentTimeMillis() + ")";
    }

    public Route findRouteByEndpoints(String start, String dest) {
        if (start == null || dest == null) return null;
        String sql = BASE_ROUTE_QUERY + " WHERE LOWER(TRIM(COALESCE(r.starting_point, r.source))) = ? AND LOWER(TRIM(r.destination)) = ? ORDER BY r.id ASC LIMIT 1";
        try {
            Route r = jdbcTemplate.queryForObject(sql, routeRowMapper, start.trim().toLowerCase(), dest.trim().toLowerCase());
            if (r != null) r.setStops(findStopsByRouteId(r.getId()));
            return r;
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    private int stopMatchScore(String stopName, String query) {
        if (stopName == null || query == null) return 0;
        String s = stopName.trim().toLowerCase();
        String q = query.trim().toLowerCase();
        if (q.isEmpty() || s.isEmpty()) return 0;
        if (s.equals(q)) return 3;
        if (s.startsWith(q) || q.startsWith(s)) return 2;
        if (s.contains(q) || (q.length() >= 3 && q.contains(s))) return 1;
        return 0;
    }

    private java.util.Map<String, Object> toStopPayload(String name, BigDecimal lat, BigDecimal lon, int order, String sourceTag) {
        java.util.Map<String, Object> m = new java.util.HashMap<>();
        m.put("stopName", name);
        m.put("latitude", lat);
        m.put("longitude", lon);
        m.put("stopOrder", order);
        m.put("source", sourceTag);
        return m;
    }

    /**
     * Resolves all stored stops between a starting location and destination.
     * Searches stored routes first (forward or reverse), then falls back to stored master_stops corridor matching.
     */
    public java.util.Map<String, Object> resolveStopsBetweenEndpoints(String startQuery, String destQuery) {
        java.util.Map<String, Object> result = new java.util.HashMap<>();
        result.put("matched", false);
        result.put("stops", List.of());

        if (startQuery == null || startQuery.isBlank() || destQuery == null || destQuery.isBlank()) {
            return result;
        }

        List<Route> allRoutes = findAllRoutes();
        Route bestRoute = null;
        int bestStartIdx = -1;
        int bestDestIdx = -1;
        int bestScore = -1;

        for (Route rt : allRoutes) {
            List<BusStop> stops = rt.getStops();
            if (stops == null || stops.size() < 2) continue;

            int sIdx = -1, sScore = 0;
            int dIdx = -1, dScore = 0;
            for (int i = 0; i < stops.size(); i++) {
                int sc = stopMatchScore(stops.get(i).getStopName(), startQuery);
                if (sc > sScore) {
                    sScore = sc;
                    sIdx = i;
                }
                int dc = stopMatchScore(stops.get(i).getStopName(), destQuery);
                if (dc > dScore) {
                    dScore = dc;
                    dIdx = i;
                }
            }

            if (sIdx >= 0 && dIdx >= 0 && sIdx != dIdx) {
                int span = Math.abs(dIdx - sIdx);
                boolean fullForward = (sIdx == 0 && dIdx == stops.size() - 1);
                int totalScore = (sScore + dScore) * 100 + span + (fullForward ? 50 : 0);
                if (totalScore > bestScore) {
                    bestScore = totalScore;
                    bestRoute = rt;
                    bestStartIdx = sIdx;
                    bestDestIdx = dIdx;
                }
            }
        }

        if (bestRoute != null) {
            List<BusStop> stops = bestRoute.getStops();
            List<java.util.Map<String, Object>> resolved = new java.util.ArrayList<>();
            int step = bestStartIdx < bestDestIdx ? 1 : -1;
            int order = 1;
            for (int i = bestStartIdx; ; i += step) {
                BusStop bs = stops.get(i);
                resolved.add(toStopPayload(bs.getStopName(), bs.getLatitude(), bs.getLongitude(), order++, "route"));
                if (i == bestDestIdx) break;
            }
            boolean isFullForward = (bestStartIdx == 0 && bestDestIdx == stops.size() - 1);
            result.put("matched", true);
            result.put("matchedRouteId", bestRoute.getId());
            result.put("matchedRouteName", bestRoute.getRouteName());
            result.put("direction", step > 0 ? "forward" : "reverse");
            result.put("isFullForwardRoute", isFullForward);
            result.put("stops", resolved);
            return result;
        }

        // Priority 2: Build corridor across stored master_stops
        List<java.util.Map<String, Object>> catalog = jdbcTemplate.queryForList(
            "SELECT stop_name, latitude, longitude FROM master_stops ORDER BY id ASC"
        );
        java.util.Map<String, Object> startCat = null, destCat = null;
        int bestS = 0, bestD = 0;
        for (var row : catalog) {
            String nm = String.valueOf(row.get("stop_name"));
            int sc = stopMatchScore(nm, startQuery);
            if (sc > bestS) { bestS = sc; startCat = row; }
            int dc = stopMatchScore(nm, destQuery);
            if (dc > bestD) { bestD = dc; destCat = row; }
        }

        if (startCat != null && destCat != null && !startCat.equals(destCat)) {
            double sLat = ((BigDecimal) startCat.get("latitude")).doubleValue();
            double sLon = ((BigDecimal) startCat.get("longitude")).doubleValue();
            double dLat = ((BigDecimal) destCat.get("latitude")).doubleValue();
            double dLon = ((BigDecimal) destCat.get("longitude")).doubleValue();
            double vx = dLat - sLat, vy = dLon - sLon;
            double vLenSq = vx * vx + vy * vy;

            List<java.util.Map.Entry<Double, java.util.Map<String, Object>>> mids = new java.util.ArrayList<>();
            if (vLenSq > 1e-8) {
                for (var row : catalog) {
                    if (row.equals(startCat) || row.equals(destCat)) continue;
                    double pLat = ((BigDecimal) row.get("latitude")).doubleValue();
                    double pLon = ((BigDecimal) row.get("longitude")).doubleValue();
                    double t = ((pLat - sLat) * vx + (pLon - sLon) * vy) / vLenSq;
                    if (t <= 0.03 || t >= 0.97) continue;
                    double projLat = sLat + t * vx;
                    double projLon = sLon + t * vy;
                    double perpKm = Math.hypot((pLat - projLat) * 111.0, (pLon - projLon) * 108.0);
                    if (perpKm <= 2.5) {
                        mids.add(java.util.Map.entry(t, row));
                    }
                }
                mids.sort(java.util.Map.Entry.comparingByKey());
            }

            List<java.util.Map<String, Object>> resolved = new java.util.ArrayList<>();
            int order = 1;
            resolved.add(toStopPayload((String) startCat.get("stop_name"), (BigDecimal) startCat.get("latitude"), (BigDecimal) startCat.get("longitude"), order++, "catalog"));
            for (var e : mids) {
                var r = e.getValue();
                resolved.add(toStopPayload((String) r.get("stop_name"), (BigDecimal) r.get("latitude"), (BigDecimal) r.get("longitude"), order++, "catalog"));
            }
            resolved.add(toStopPayload((String) destCat.get("stop_name"), (BigDecimal) destCat.get("latitude"), (BigDecimal) destCat.get("longitude"), order, "catalog"));
            result.put("matched", true);
            result.put("direction", "corridor");
            result.put("isFullForwardRoute", false);
            result.put("stops", resolved);
        }

        return result;
    }

    public void createStop(int routeId, String stopName, BigDecimal lat, BigDecimal lon, Integer stopOrder) {
        if (stopName == null || stopName.isBlank()) return;
        String cleanName = stopName.trim();

        // Prevent duplicate stops within the same route
        Integer dupCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bus_stops WHERE route_id = ? AND LOWER(TRIM(stop_name)) = ?",
            Integer.class, routeId, cleanName.toLowerCase()
        );
        if (dupCount != null && dupCount > 0) {
            return;
        }

        if (stopOrder == null || stopOrder <= 0) {
            Integer maxOrder = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(stop_order), 0) FROM bus_stops WHERE route_id = ?",
                Integer.class,
                routeId
            );
            stopOrder = (maxOrder != null ? maxOrder : 0) + 1;
        }

        Integer catalogId = findOrCreateCatalogStop(cleanName, lat, lon);
        try {
            String sql = "INSERT INTO bus_stops (route_id, stop_name, latitude, longitude, stop_order, catalog_stop_id) VALUES (?, ?, ?, ?, ?, ?)";
            jdbcTemplate.update(sql, routeId, cleanName, lat, lon, stopOrder, catalogId);
        } catch (Exception e) {
            // Fallback if catalog_stop_id column isn't present yet
            String sql = "INSERT INTO bus_stops (route_id, stop_name, latitude, longitude, stop_order) VALUES (?, ?, ?, ?, ?)";
            jdbcTemplate.update(sql, routeId, cleanName, lat, lon, stopOrder);
        }
        updateOriginalRouteGeometry(routeId, null);
    }

    public void updateStop(int stopId, String stopName, BigDecimal lat, BigDecimal lon, Integer stopOrder) {
        updateStop(stopId, stopName, lat, lon, stopOrder, null);
    }

    public void updateStop(int stopId, String stopName, BigDecimal lat, BigDecimal lon, Integer stopOrder, String scheduledTime) {
        BusStop existing = findStopById(stopId);
        try {
            String sql = "UPDATE bus_stops SET stop_name = ?, latitude = ?, longitude = ?, stop_order = ?, scheduled_time = ? WHERE id = ?";
            jdbcTemplate.update(sql, stopName, lat, lon, stopOrder,
                    (scheduledTime != null && !scheduledTime.isBlank()) ? scheduledTime.trim() : null, stopId);
        } catch (Exception e) {
            String sql = "UPDATE bus_stops SET stop_name = ?, latitude = ?, longitude = ?, stop_order = ? WHERE id = ?";
            jdbcTemplate.update(sql, stopName, lat, lon, stopOrder, stopId);
        }
        if (existing != null && existing.getRouteId() != null) {
            updateOriginalRouteGeometry(existing.getRouteId(), null);
        }
    }

    public void updateStopScheduledTime(int stopId, String scheduledTime) {
        try {
            jdbcTemplate.update("UPDATE bus_stops SET scheduled_time = ? WHERE id = ?",
                    (scheduledTime != null && !scheduledTime.isBlank()) ? scheduledTime.trim() : null, stopId);
        } catch (Exception ignored) {}
    }

    public void deleteStop(int stopId) {
        BusStop existing = findStopById(stopId);
        jdbcTemplate.update("DELETE FROM bus_stops WHERE id = ?", stopId);
        if (existing != null && existing.getRouteId() != null) {
            updateOriginalRouteGeometry(existing.getRouteId(), null);
        }
    }

    public int countRoutes() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM routes", Integer.class);
        return count != null ? count : 0;
    }

    public List<java.util.Map<String, Object>> findAllStopCoordinates() {
        String sql = "SELECT stop_name, latitude, longitude FROM bus_stops WHERE latitude IS NOT NULL AND longitude IS NOT NULL";
        return jdbcTemplate.queryForList(sql);
    }
}

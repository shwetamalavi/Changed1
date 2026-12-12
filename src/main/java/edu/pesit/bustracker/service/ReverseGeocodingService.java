package edu.pesit.bustracker.service;

import edu.pesit.bustracker.dao.RouteDao;
import org.springframework.boot.json.JsonParser;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ReverseGeocodingService {

    private static final long CACHE_TTL_MS = 10 * 60 * 1000L;
    private static final long NOMINATIM_MIN_INTERVAL_MS = 1100L;
    private static final int MAX_CACHE_ENTRIES = 1000;

    private final HaversineService haversineService;
    private final RouteDao routeDao;
    private final JsonParser jsonParser = JsonParserFactory.getJsonParser();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(3500))
            .build();

    private final Map<String, CachedResult> cache = new ConcurrentHashMap<>();
    private final Map<String, CachedSearchResult> searchCache = new ConcurrentHashMap<>();
    private final Object nominatimLock = new Object();
    private long lastNominatimCallMs = 0L;

    private static class CachedSearchResult {
        final Map<String, Object> data;
        final long expiresAtMs;

        CachedSearchResult(Map<String, Object> data, long expiresAtMs) {
            this.data = data;
            this.expiresAtMs = expiresAtMs;
        }
    }

    public ReverseGeocodingService(HaversineService haversineService, RouteDao routeDao) {
        this.haversineService = haversineService;
        this.routeDao = routeDao;
    }

    private static class CachedResult {
        final Map<String, Object> data;
        final long expiresAtMs;

        CachedResult(Map<String, Object> data, long expiresAtMs) {
            this.data = data;
            this.expiresAtMs = expiresAtMs;
        }
    }

    /**
     * Converts GPS coordinates into human-readable address details using cached OSM Nominatim
     * lookup, BigDataCloud fallback, and nearest transit stop distance context.
     */
    public Map<String, Object> reverseGeocode(double lat, double lon) {
        if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90.0 || Math.abs(lon) > 180.0
                || (Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001)) {
            Map<String, Object> invalid = new LinkedHashMap<>();
            invalid.put("success", false);
            invalid.put("error", "Invalid GPS coordinates");
            return invalid;
        }

        String cacheKey = String.format(Locale.US, "%.4f,%.4f", lat, lon);
        long now = System.currentTimeMillis();
        CachedResult cached = cache.get(cacheKey);
        if (cached != null && now < cached.expiresAtMs) {
            Map<String, Object> hit = new LinkedHashMap<>(cached.data);
            hit.put("latitude", lat);
            hit.put("longitude", lon);
            hit.put("cached", true);
            return hit;
        }

        NearestStopMatch nearest = findNearestStop(lat, lon);
        Map<String, Object> resolved = queryNominatim(lat, lon);
        if (resolved == null) {
            resolved = queryBigDataCloud(lat, lon);
        }
        if (resolved == null) {
            resolved = queryPhotonReverse(lat, lon);
        }

        Map<String, Object> result = buildResponsePayload(lat, lon, resolved, nearest);
        result.put("geocoder_reachable", resolved != null);
        if (cache.size() >= MAX_CACHE_ENTRIES) {
            cache.clear();
        }
        cache.put(cacheKey, new CachedResult(result, now + CACHE_TTL_MS));

        Map<String, Object> out = new LinkedHashMap<>(result);
        out.put("cached", false);
        return out;
    }

    private Map<String, Object> queryNominatim(double lat, double lon) {
        try {
            synchronized (nominatimLock) {
                long waitMs = NOMINATIM_MIN_INTERVAL_MS - (System.currentTimeMillis() - lastNominatimCallMs);
                if (waitMs > 0) {
                    Thread.sleep(Math.min(waitMs, NOMINATIM_MIN_INTERVAL_MS));
                }
                lastNominatimCallMs = System.currentTimeMillis();
            }

            String url = String.format(Locale.US,
                    "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.6f&lon=%.6f&addressdetails=1&zoom=18&accept-language=en",
                    lat, lon);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(4500))
                    .header("User-Agent", "TRANSITX-BusTracker/1.0 (https://transitx.shwetamalavi26.workers.dev)")
                    .header("Accept", "application/json")
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) {
                return null;
            }

            Map<String, Object> json = jsonParser.parseMap(resp.body());
            if (json.containsKey("error")) {
                return null;
            }

            Map<String, Object> addr = asMap(json.get("address"));
            String landmark = firstNonBlank(str(json.get("name")), str(addr.get("amenity")),
                    str(addr.get("building")), str(addr.get("shop")), str(addr.get("leisure")));
            String houseNum = str(addr.get("house_number"));
            String roadRaw = firstNonBlank(str(addr.get("road")), str(addr.get("pedestrian")),
                    str(addr.get("footway")), str(addr.get("path")), str(addr.get("highway")));
            String road = (houseNum != null && roadRaw != null) ? (houseNum + " " + roadRaw) : roadRaw;
            String area = firstNonBlank(str(addr.get("neighbourhood")), str(addr.get("suburb")),
                    str(addr.get("quarter")), str(addr.get("residential")), str(addr.get("hamlet")),
                    str(addr.get("locality")), str(addr.get("village")));
            String city = firstNonBlank(str(addr.get("city")), str(addr.get("town")),
                    str(addr.get("municipality")), str(addr.get("county")));
            String district = firstNonBlank(str(addr.get("state_district")), str(addr.get("district")));
            String state = str(addr.get("state"));
            String postcode = str(addr.get("postcode"));
            String country = str(addr.get("country"));
            String displayName = str(json.get("display_name"));

            Map<String, Object> parsed = new LinkedHashMap<>();
            parsed.put("landmark", landmark);
            parsed.put("road", road);
            parsed.put("area", area);
            parsed.put("city", city);
            parsed.put("district", district);
            parsed.put("state", state);
            parsed.put("postcode", postcode);
            parsed.put("country", country);
            parsed.put("display_name", displayName);
            parsed.put("source", "nominatim");
            return parsed;
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> queryPhotonReverse(double lat, double lon) {
        try {
            String url = String.format(Locale.US,
                    "https://photon.komoot.io/reverse?lat=%.6f&lon=%.6f&limit=1",
                    lat, lon);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(4000))
                    .header("User-Agent", "TRANSITX-BusTracker/1.0")
                    .header("Accept", "application/json")
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) {
                return null;
            }

            Map<String, Object> json = jsonParser.parseMap(resp.body());
            Object featuresObj = json.get("features");
            if (!(featuresObj instanceof List<?> features) || features.isEmpty()) {
                return null;
            }
            Map<String, Object> first = asMap(features.get(0));
            Map<String, Object> props = asMap(first.get("properties"));
            Map<String, Object> geom = asMap(first.get("geometry"));

            String landmark = str(props.get("name"));
            if (landmark != null && geom.get("coordinates") instanceof List<?> coords && coords.size() >= 2) {
                double fLon = ((Number) coords.get(0)).doubleValue();
                double fLat = ((Number) coords.get(1)).doubleValue();
                if (haversineService.calculateDistance(lat, lon, fLat, fLon) > 0.20) {
                    landmark = null;
                }
            }

            String road = str(props.get("street"));
            String area = firstNonBlank(str(props.get("district")), str(props.get("locality")), str(props.get("suburb")));
            String city = firstNonBlank(str(props.get("city")), str(props.get("town")), str(props.get("village")));
            String district = str(props.get("county"));
            String state = str(props.get("state"));
            String postcode = str(props.get("postcode"));
            String country = str(props.get("country"));

            if (road == null && area == null && city == null && landmark == null) {
                return null;
            }

            Map<String, Object> parsed = new LinkedHashMap<>();
            parsed.put("landmark", landmark);
            parsed.put("road", road);
            parsed.put("area", area);
            parsed.put("city", city);
            parsed.put("district", district);
            parsed.put("state", state);
            parsed.put("postcode", postcode);
            parsed.put("country", country);
            parsed.put("display_name", null);
            parsed.put("source", "photon");
            return parsed;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Searches real geographical places across India (biased around Karnataka/Shivamogga)
     * using Nominatim with short-lived caching and structured category/address metadata.
     */
    public Map<String, Object> searchPlacesWithStatus(String query) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> results = new ArrayList<>();
        if (query == null || query.trim().length() < 2) {
            out.put("places", results);
            out.put("geocoding_available", true);
            return out;
        }
        String trimmed = query.trim();
        String cacheKey = trimmed.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        CachedSearchResult cached = searchCache.get(cacheKey);
        if (cached != null && now < cached.expiresAtMs) {
            return new LinkedHashMap<>(cached.data);
        }

        boolean nominatimOk = false;
        Set<String> seenCoords = new LinkedHashSet<>();

        try {
            synchronized (nominatimLock) {
                long waitMs = 350L - (System.currentTimeMillis() - lastNominatimCallMs);
                if (waitMs > 0) {
                    Thread.sleep(Math.min(waitMs, 350L));
                }
                lastNominatimCallMs = System.currentTimeMillis();
            }

            String encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8);
            String nomUrl = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=8"
                    + "&viewbox=74.0,16.5,78.5,11.5&countrycodes=in&accept-language=en&q=" + encoded;
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(nomUrl))
                    .timeout(Duration.ofMillis(3500))
                    .header("User-Agent", "TRANSITX-BusTracker/1.0 (https://transitx.shwetamalavi26.workers.dev)")
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200 && resp.body() != null && resp.body().trim().startsWith("[")) {
                nominatimOk = true;
                List<Object> list = jsonParser.parseList(resp.body());
                for (Object item : list) {
                    Map<String, Object> row = asMap(item);
                    String latS = str(row.get("lat"));
                    String lonS = str(row.get("lon"));
                    if (latS == null || lonS == null) continue;
                    double lat = Double.parseDouble(latS);
                    double lon = Double.parseDouble(lonS);
                    String coordKey = String.format(Locale.US, "%.3f,%.3f", lat, lon);
                    if (!seenCoords.add(coordKey)) continue;
                    Map<String, Object> addr = asMap(row.get("address"));
                    String primary = firstNonBlank(
                            str(row.get("name")),
                            str(addr.get("road")),
                            str(addr.get("neighbourhood")),
                            str(addr.get("suburb")),
                            str(addr.get("village")),
                            str(addr.get("town")),
                            str(addr.get("city")),
                            trimmed);
                    String context = joinDistinct(
                            str(addr.get("road")),
                            str(addr.get("suburb")),
                            str(addr.get("village")),
                            str(addr.get("town")),
                            str(addr.get("city")),
                            str(addr.get("state_district")),
                            str(addr.get("state")),
                            str(addr.get("postcode")));
                    String fullFormatted = joinDistinct(primary, context);
                    if (fullFormatted.isEmpty()) {
                        fullFormatted = firstNonBlank(str(row.get("display_name")), primary);
                    }
                    String osmClass = str(row.get("class"));
                    String osmType = str(row.get("type"));
                    String category = classifyOsmCategory(osmClass, osmType);
                    String iconType = classifyOsmIcon(osmClass, osmType);

                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("stop_name", primary);
                    entry.put("subtitle", firstNonBlank(context, str(row.get("display_name")), "India"));
                    entry.put("formatted_address", fullFormatted);
                    entry.put("category", category);
                    entry.put("icon_type", iconType);
                    entry.put("latitude", lat);
                    entry.put("longitude", lon);
                    entry.put("source", "nominatim");
                    results.add(entry);
                }
            }
        } catch (Exception ignored) {
        }

        out.put("places", results);
        out.put("geocoding_available", nominatimOk);
        if (nominatimOk) {
            if (searchCache.size() >= 300) searchCache.clear();
            searchCache.put(cacheKey, new CachedSearchResult(out, now + 5 * 60 * 1000L));
        }
        return out;
    }

    private static String classifyOsmCategory(String osmClass, String osmType) {
        String c = osmClass != null ? osmClass.toLowerCase(Locale.ROOT) : "";
        String t = osmType != null ? osmType.toLowerCase(Locale.ROOT) : "";
        if (t.contains("bus") || t.contains("station") || t.contains("halt") || "railway".equals(c)) {
            return "Transit / Station";
        }
        if (t.contains("university") || t.contains("college") || t.contains("school")) {
            return "Education / Campus";
        }
        if ("place".equals(c)) {
            if ("city".equals(t) || "town".equals(t)) return "City / Town";
            if ("village".equals(t) || "hamlet".equals(t)) return "Village";
            if ("suburb".equals(t) || "neighbourhood".equals(t) || "quarter".equals(t)) return "Area / Locality";
            return "Place";
        }
        if ("highway".equals(c)) return "Road / Street";
        if ("amenity".equals(c) || "tourism".equals(c) || "shop".equals(c) || "building".equals(c)) return "Landmark";
        return "Location";
    }

    private static String classifyOsmIcon(String osmClass, String osmType) {
        String c = osmClass != null ? osmClass.toLowerCase(Locale.ROOT) : "";
        String t = osmType != null ? osmType.toLowerCase(Locale.ROOT) : "";
        if (t.contains("bus") || t.contains("station") || "railway".equals(c)) return "transit";
        if (t.contains("university") || t.contains("college") || t.contains("school")) return "education";
        if ("place".equals(c) && ("city".equals(t) || "town".equals(t) || "village".equals(t))) return "city";
        if ("highway".equals(c)) return "road";
        return "pin";
    }

    public List<Map<String, Object>> searchPlaces(String query) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> places = (List<Map<String, Object>>) searchPlacesWithStatus(query).get("places");
        return places != null ? places : List.of();
    }

    private Map<String, Object> queryBigDataCloud(double lat, double lon) {
        try {
            String url = String.format(Locale.US,
                    "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.6f&longitude=%.6f&localityLanguage=en",
                    lat, lon);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(4000))
                    .header("Accept", "application/json")
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) {
                return null;
            }

            Map<String, Object> json = jsonParser.parseMap(resp.body());
            String area = str(json.get("locality"));
            String city = firstNonBlank(str(json.get("city")), area);
            String state = str(json.get("principalSubdivision"));
            String postcode = str(json.get("postcode"));
            String country = str(json.get("countryName"));

            if (area == null && city == null && state == null) {
                return null;
            }

            Map<String, Object> parsed = new LinkedHashMap<>();
            parsed.put("landmark", null);
            parsed.put("road", null);
            parsed.put("area", area);
            parsed.put("city", city);
            parsed.put("district", null);
            parsed.put("state", state);
            parsed.put("postcode", postcode);
            parsed.put("country", country);
            parsed.put("display_name", null);
            parsed.put("source", "bigdatacloud");
            return parsed;
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Object> buildResponsePayload(
            double lat, double lon, Map<String, Object> geo, NearestStopMatch nearest) {

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("latitude", lat);
        out.put("longitude", lon);

        String landmark = geo != null ? str(geo.get("landmark")) : null;
        String road = geo != null ? str(geo.get("road")) : null;
        String area = geo != null ? str(geo.get("area")) : null;
        String city = geo != null ? str(geo.get("city")) : null;
        String district = geo != null ? str(geo.get("district")) : null;
        String state = geo != null ? str(geo.get("state")) : null;
        String postcode = geo != null ? str(geo.get("postcode")) : null;
        String country = geo != null ? str(geo.get("country")) : null;
        String displayName = geo != null ? str(geo.get("display_name")) : null;
        String source = geo != null ? str(geo.get("source")) : "stop-fallback";

        String shortName = joinDistinct(landmark, road, area, city);
        if (shortName.isEmpty()) {
            shortName = joinDistinct(area, city, state);
        }
        if (shortName.isEmpty() && nearest != null) {
            shortName = nearest.label;
        }
        if (shortName.isEmpty()) {
            shortName = String.format(Locale.US, "%.5f, %.5f", lat, lon);
        }

        String formattedFull = joinDistinct(landmark, road, area, city, district, state, postcode, country);
        boolean hasGranularDetails = (landmark != null || road != null || area != null);
        String fullAddress = (!hasGranularDetails && displayName != null && displayName.length() > formattedFull.length())
                ? displayName
                : (!formattedFull.isEmpty() ? formattedFull : (displayName != null ? displayName : ""));
        if (fullAddress.isEmpty() && nearest != null) {
            fullAddress = nearest.label;
        }
        if (fullAddress.isEmpty()) {
            fullAddress = shortName;
        }

        out.put("short_name", shortName);
        out.put("full_address", fullAddress);
        out.put("road", road);
        out.put("area", area);
        out.put("city", city);
        out.put("district", district);
        out.put("state", state);
        out.put("postcode", postcode);
        out.put("country", country);
        out.put("source", source);

        if (nearest != null) {
            out.put("nearest_stop", nearest.stopName);
            out.put("nearest_stop_distance_km", nearest.distanceKm);
            out.put("nearest_stop_label", nearest.label);
        } else {
            out.put("nearest_stop", null);
            out.put("nearest_stop_distance_km", null);
            out.put("nearest_stop_label", null);
        }

        return out;
    }

    private static class NearestStopMatch {
        final String stopName;
        final double distanceKm;
        final String label;

        NearestStopMatch(String stopName, double distanceKm, String label) {
            this.stopName = stopName;
            this.distanceKm = distanceKm;
            this.label = label;
        }
    }

    private NearestStopMatch findNearestStop(double lat, double lon) {
        try {
            List<Map<String, Object>> stops = routeDao.findAllStopCoordinates();
            if (stops == null || stops.isEmpty()) return null;

            String bestName = null;
            double bestDistKm = Double.MAX_VALUE;
            for (Map<String, Object> row : stops) {
                Object latObj = row.get("latitude");
                Object lonObj = row.get("longitude");
                Object nameObj = row.get("stop_name");
                if (latObj == null || lonObj == null || nameObj == null) continue;
                double sLat = ((Number) latObj).doubleValue();
                double sLon = ((Number) lonObj).doubleValue();
                double d = haversineService.calculateDistance(lat, lon, sLat, sLon);
                if (d < bestDistKm) {
                    bestDistKm = d;
                    bestName = String.valueOf(nameObj).trim();
                }
            }

            if (bestName == null || bestDistKm > 25.0) return null;
            double roundedKm = Math.round(bestDistKm * 100.0) / 100.0;
            String label;
            if (bestDistKm < 0.08) {
                label = "At " + bestName;
            } else if (bestDistKm < 1.0) {
                label = Math.round(bestDistKm * 1000.0) + " m from " + bestName;
            } else {
                label = String.format(Locale.US, "%.2f km from %s", roundedKm, bestName);
            }
            return new NearestStopMatch(bestName, roundedKm, label);
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object obj) {
        return (obj instanceof Map<?, ?> m) ? (Map<String, Object>) m : Map.of();
    }

    private static String str(Object obj) {
        if (obj == null) return null;
        String s = String.valueOf(obj).trim();
        return s.isEmpty() ? null : s;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private static String joinDistinct(String... values) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> parts = new ArrayList<>();
        for (String v : values) {
            if (v == null || v.isBlank()) continue;
            String norm = v.trim().toLowerCase(Locale.ROOT);
            if (seen.add(norm)) {
                parts.add(v.trim());
            }
        }
        return String.join(", ", parts);
    }
}

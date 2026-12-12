package edu.pesit.bustracker.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.json.JsonParser;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class GoogleMapsService {

    private final RoutingService routingService;
    private final ReverseGeocodingService reverseGeocodingService;
    private final JsonParser jsonParser = JsonParserFactory.getJsonParser();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(4000))
            .build();
    private final Map<String, CachedSuggestion> suggestCache = new ConcurrentHashMap<>();

    private static class CachedSuggestion {
        final List<Map<String, Object>> items;
        final long expiresAtMs;

        CachedSuggestion(List<Map<String, Object>> items, long expiresAtMs) {
            this.items = items;
            this.expiresAtMs = expiresAtMs;
        }
    }

    @Value("${app.google.maps.api-key:}")
    private String apiKey;

    public GoogleMapsService(RoutingService routingService, ReverseGeocodingService reverseGeocodingService) {
        this.routingService = routingService;
        this.reverseGeocodingService = reverseGeocodingService;
    }

    public boolean isGoogleApiConfigured() {
        if (apiKey == null) return false;
        String k = apiKey.trim();
        String lower = k.toLowerCase(Locale.ROOT);
        return !k.isEmpty()
                && !k.startsWith("YOUR_")
                && !k.startsWith("<")
                && !lower.contains("placeholder")
                && !lower.contains("replace")
                && k.length() >= 15;
    }

    public String getApiKey() {
        return apiKey != null ? apiKey.trim() : "";
    }

    /**
     * Calculates a dynamic road route from origin (e.g. actual live bus GPS) to any arbitrary destination
     * using Google Routes API v2 when configured, or live OSRM road routing otherwise.
     */
    @SuppressWarnings("unchecked")
    public RoutingService.RoadPathResult computeDynamicRoute(double originLat, double originLon, double destLat, double destLon) {
        if (isGoogleApiConfigured()) {
            try {
                String body = String.format(Locale.US, """
                    {
                      "origin": { "location": { "latLng": { "latitude": %.7f, "longitude": %.7f } } },
                      "destination": { "location": { "latLng": { "latitude": %.7f, "longitude": %.7f } } },
                      "travelMode": "DRIVE",
                      "routingPreference": "TRAFFIC_AWARE",
                      "polylineQuality": "OVERVIEW"
                    }
                    """, originLat, originLon, destLat, destLon);

                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create("https://routes.googleapis.com/directions/v2:computeRoutes"))
                        .timeout(Duration.ofMillis(5000))
                        .header("Content-Type", "application/json")
                        .header("X-Goog-Api-Key", getApiKey())
                        .header("X-Goog-FieldMask", "routes.distanceMeters,routes.duration,routes.polyline.encodedPolyline")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();

                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200 && resp.body() != null) {
                    Map<String, Object> parsed = jsonParser.parseMap(resp.body());
                    if (parsed.get("routes") instanceof List<?> routes && !routes.isEmpty() && routes.get(0) instanceof Map<?, ?> r0) {
                        double meters = r0.get("distanceMeters") instanceof Number n ? n.doubleValue() : 0.0;
                        String durStr = r0.get("duration") != null ? r0.get("duration").toString() : "0s";
                        double seconds = parseDurationSeconds(durStr);

                        String encoded = null;
                        if (r0.get("polyline") instanceof Map<?, ?> polyMap && polyMap.get("encodedPolyline") != null) {
                            encoded = polyMap.get("encodedPolyline").toString();
                        }
                        List<double[]> coords = encoded != null ? decodePolyline(encoded) : List.of();
                        if (coords.size() >= 2 && meters > 0) {
                            double distKm = round2(meters / 1000.0);
                            double durMin = Math.max(1.0, round1(seconds / 60.0));
                            return new RoutingService.RoadPathResult(
                                    true, coords, routingService.serializeLatLonGeometry(coords),
                                    distKm, durMin, distKm, durMin, "google_routes_api"
                            );
                        }
                    }
                }
            } catch (Exception e) {
                System.err.println("[GoogleRoutesService notice]: " + e.getMessage());
            }
        }

        // Fallback to live OpenStreetMap OSRM driving route (never static or fake coordinates)
        List<double[]> waypoints = List.of(new double[]{originLat, originLon}, new double[]{destLat, destLon});
        return routingService.fetchRoadRouteGeometry(waypoints);
    }

    /**
     * Searches any place/destination with Google Places API (New) when configured,
     * or live Photon (Komoot) places search biased toward Shivamogga & Karnataka.
     * Public Nominatim is never called for type-ahead autocomplete.
     */
    public Map<String, Object> autocompletePlacesWithStatus(String query) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (query == null || query.trim().length() < 2) {
            out.put("predictions", List.of());
            out.put("geocoding_available", true);
            return out;
        }
        String trimmed = query.trim();

        if (isGoogleApiConfigured()) {
            try {
                String safeInput = trimmed.replace("\\", "\\\\").replace("\"", "\\\"");
                String payload = """
                    {
                      "input": "%s",
                      "includedRegionCodes": ["in"],
                      "locationBias": {
                        "circle": {
                          "center": { "latitude": 13.9299, "longitude": 75.5681 },
                          "radius": 50000.0
                        }
                      }
                    }
                    """.formatted(safeInput);

                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create("https://places.googleapis.com/v1/places:autocomplete"))
                        .timeout(Duration.ofMillis(4500))
                        .header("Content-Type", "application/json")
                        .header("X-Goog-Api-Key", getApiKey())
                        .header("X-Goog-FieldMask", "suggestions.placePrediction.placeId,suggestions.placePrediction.text.text,suggestions.placePrediction.structuredFormat,suggestions.placePrediction.types")
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build();

                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200 && resp.body() != null) {
                    Map<String, Object> parsed = jsonParser.parseMap(resp.body());
                    if (parsed.get("suggestions") instanceof List<?> sugs) {
                        List<Map<String, Object>> googleOut = new ArrayList<>();
                        for (Object sObj : sugs) {
                            if (!(sObj instanceof Map<?, ?> sMap)) continue;
                            if (!(sMap.get("placePrediction") instanceof Map<?, ?> pred)) continue;
                            String placeId = pred.get("placeId") != null ? pred.get("placeId").toString() : null;
                            String fullText = null;
                            if (pred.get("text") instanceof Map<?, ?> tMap && tMap.get("text") != null) {
                                fullText = tMap.get("text").toString();
                            }
                            String mainText = fullText;
                            String secText = "";
                            if (pred.get("structuredFormat") instanceof Map<?, ?> sf) {
                                if (sf.get("mainText") instanceof Map<?, ?> mMap && mMap.get("text") != null) {
                                    mainText = mMap.get("text").toString();
                                }
                                if (sf.get("secondaryText") instanceof Map<?, ?> secMap && secMap.get("text") != null) {
                                    secText = secMap.get("text").toString();
                                }
                            }
                            if (placeId == null || mainText == null) continue;
                            String typesStr = pred.get("types") != null ? pred.get("types").toString().toLowerCase(Locale.ROOT) : "";
                            Map<String, Object> entry = new LinkedHashMap<>();
                            entry.put("place_id", placeId);
                            entry.put("name", mainText);
                            entry.put("subtitle", !secText.isBlank() ? secText : fullText);
                            entry.put("formatted_address", fullText != null ? fullText : mainText);
                            entry.put("description", fullText != null ? fullText : mainText);
                            entry.put("category", classifyTextCategory(typesStr, mainText));
                            entry.put("icon_type", classifyTextIcon(typesStr, mainText));
                            entry.put("source", "google_places");
                            googleOut.add(entry);
                        }
                        if (!googleOut.isEmpty()) {
                            out.put("predictions", googleOut);
                            out.put("geocoding_available", true);
                            return out;
                        }
                    }
                }
            } catch (Exception e) {
                System.err.println("[GooglePlacesAutocomplete notice]: " + e.getMessage());
            }
        }

        // Photon (OpenStreetMap-backed type-ahead search) biased to Shivamogga/Karnataka
        List<Map<String, Object>> photonItems = fetchPhotonPlaces(trimmed);
        boolean photonOk = photonItems != null;
        List<Map<String, Object>> combined = new ArrayList<>();
        if (photonItems != null) {
            combined.addAll(photonItems);
        }

        List<Map<String, Object>> ranked = rankAndDeduplicatePlaces(trimmed, combined);
        out.put("predictions", ranked);
        out.put("geocoding_available", photonOk);
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> fetchPhotonPlaces(String trimmed) {
        String key = "photon:" + trimmed.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        CachedSuggestion cached = suggestCache.get(key);
        if (cached != null && now < cached.expiresAtMs) {
            return cached.items;
        }
        try {
            String encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8);
            String url = "https://photon.komoot.io/api/"
                    + "?q=" + encoded
                    + "&lat=13.9299&lon=75.5681&lang=en&limit=10";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(3800))
                    .header("User-Agent", "TRANSITX-BusTracker/1.0 (https://transitx.shwetamalavi26.workers.dev)")
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200 || resp.body() == null) {
                return null;
            }
            Map<String, Object> parsed = jsonParser.parseMap(resp.body());
            Object featObj = parsed.get("features");
            if (!(featObj instanceof List<?> features)) {
                return List.of();
            }

            List<Map<String, Object>> items = new ArrayList<>();
            for (Object fObj : features) {
                if (!(fObj instanceof Map<?, ?> fMap)) continue;
                Object geomObj = fMap.get("geometry");
                Object propsObj = fMap.get("properties");
                if (!(geomObj instanceof Map<?, ?> geomMap) || !(propsObj instanceof Map<?, ?> props)) continue;
                Object coordsObj = geomMap.get("coordinates");
                if (!(coordsObj instanceof List<?> coords) || coords.size() < 2) continue;
                if (!(coords.get(0) instanceof Number lonN) || !(coords.get(1) instanceof Number latN)) continue;

                double lat = latN.doubleValue();
                double lon = lonN.doubleValue();
                String name = props.get("name") != null ? props.get("name").toString().trim() : "";
                String street = props.get("street") != null ? props.get("street").toString().trim() : "";
                String locality = props.get("locality") != null ? props.get("locality").toString().trim()
                        : (props.get("district") != null ? props.get("district").toString().trim() : "");
                String city = props.get("city") != null ? props.get("city").toString().trim() : "";
                String county = props.get("county") != null ? props.get("county").toString().trim() : "";
                String stateName = props.get("state") != null ? props.get("state").toString().trim() : "";
                String country = props.get("country") != null ? props.get("country").toString().trim() : "";
                String postcode = props.get("postcode") != null ? props.get("postcode").toString().trim() : "";
                String osmKey = props.get("osm_key") != null ? props.get("osm_key").toString() : "";
                String osmVal = props.get("osm_value") != null ? props.get("osm_value").toString() : "";

                if (name.isEmpty()) {
                    name = !street.isEmpty() ? street : (!locality.isEmpty() ? locality : (!city.isEmpty() ? city : trimmed));
                }

                List<String> subParts = new ArrayList<>();
                for (String part : new String[]{street, locality, city, county, stateName, postcode, country}) {
                    if (part != null && !part.isBlank() && !part.equalsIgnoreCase(name) && !subParts.contains(part)) {
                        subParts.add(part);
                    }
                }
                String subtitle = subParts.isEmpty() ? "India" : String.join(", ", subParts);
                String formatted = subParts.isEmpty() ? name : (name + ", " + subtitle);
                String hint = (osmKey + " " + osmVal + " " + subtitle).trim();

                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("place_id", String.format(Locale.US, "photon:%.6f,%.6f", lat, lon));
                entry.put("name", name);
                entry.put("subtitle", subtitle);
                entry.put("formatted_address", formatted);
                entry.put("description", formatted);
                entry.put("category", classifyTextCategory(hint, name));
                entry.put("icon_type", classifyTextIcon(hint, name));
                entry.put("latitude", lat);
                entry.put("longitude", lon);
                entry.put("source", "photon");
                items.add(entry);
            }

            if (suggestCache.size() >= 300) suggestCache.clear();
            suggestCache.put(key, new CachedSuggestion(items, now + 5 * 60 * 1000L));
            return items;
        } catch (Exception e) {
            System.err.println("[PhotonPlaces notice]: " + e.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> fetchArcGisSuggestions(String trimmed) {
        String key = trimmed.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        CachedSuggestion cached = suggestCache.get(key);
        if (cached != null && now < cached.expiresAtMs) {
            return cached.items;
        }
        try {
            String encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8);
            String url = "https://geocode.arcgis.com/arcgis/rest/services/World/GeocodeServer/suggest"
                    + "?text=" + encoded
                    + "&location=75.5681,13.9299&countryCode=IND&maxSuggestions=12&f=json";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(3500))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200 || resp.body() == null) {
                return null;
            }
            Map<String, Object> parsed = jsonParser.parseMap(resp.body());
            Object sugObj = parsed.get("suggestions");
            if (!(sugObj instanceof List<?> sugs)) {
                return List.of();
            }

            List<Map<String, Object>> items = new ArrayList<>();
            for (Object sObj : sugs) {
                if (!(sObj instanceof Map<?, ?> sMap)) continue;
                if (Boolean.TRUE.equals(sMap.get("isCollection"))) continue;
                String rawText = sMap.get("text") != null ? sMap.get("text").toString().trim() : "";
                String magicKey = sMap.get("magicKey") != null ? sMap.get("magicKey").toString().trim() : "";
                if (rawText.isEmpty() || magicKey.isEmpty()) continue;

                String cleanAddr = rawText.endsWith(", IND")
                        ? rawText.substring(0, rawText.length() - 5) + ", India"
                        : rawText;
                int commaIdx = cleanAddr.indexOf(',');
                String name = commaIdx > 0 ? cleanAddr.substring(0, commaIdx).trim() : cleanAddr;
                String subtitle = commaIdx > 0 ? cleanAddr.substring(commaIdx + 1).trim() : "India";

                String placeId = "arcgis:"
                        + Base64.getUrlEncoder().withoutPadding().encodeToString(magicKey.getBytes(StandardCharsets.UTF_8))
                        + "."
                        + Base64.getUrlEncoder().withoutPadding().encodeToString(rawText.getBytes(StandardCharsets.UTF_8));

                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("place_id", placeId);
                entry.put("name", name);
                entry.put("subtitle", subtitle);
                entry.put("formatted_address", cleanAddr);
                entry.put("description", cleanAddr);
                entry.put("category", classifyTextCategory(subtitle, name));
                entry.put("icon_type", classifyTextIcon(subtitle, name));
                entry.put("source", "arcgis");
                items.add(entry);
            }
            if (suggestCache.size() >= 300) suggestCache.clear();
            suggestCache.put(key, new CachedSuggestion(items, now + 5 * 60 * 1000L));
            return items;
        } catch (Exception e) {
            return null;
        }
    }

    private List<Map<String, Object>> rankAndDeduplicatePlaces(String query, List<Map<String, Object>> items) {
        String qLower = query.toLowerCase(Locale.ROOT).trim();
        Map<String, Map<String, Object>> deduped = new LinkedHashMap<>();
        Set<String> seenCoords = new LinkedHashSet<>();

        for (Map<String, Object> item : items) {
            String name = item.get("name") != null ? item.get("name").toString().trim() : "";
            String fmt = item.get("formatted_address") != null ? item.get("formatted_address").toString().trim() : "";
            String sub = item.get("subtitle") != null ? item.get("subtitle").toString().trim() : "";
            if (name.isEmpty()) continue;

            if (item.get("latitude") instanceof Number nLat && item.get("longitude") instanceof Number nLon) {
                String cKey = String.format(Locale.US, "%.3f,%.3f", nLat.doubleValue(), nLon.doubleValue());
                if (!seenCoords.add(cKey)) continue;
            }

            String normName = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
            String regionHint = extractCityOrStateKey(sub);
            String dedupKey = normName + "|" + regionHint;
            if (!deduped.containsKey(dedupKey)) {
                deduped.put(dedupKey, item);
            } else {
                // Prefer entries that already carry coordinates if duplicate
                Map<String, Object> existing = deduped.get(dedupKey);
                if (existing.get("latitude") == null && item.get("latitude") != null) {
                    deduped.put(dedupKey, item);
                }
            }
        }

        List<Map<String, Object>> list = new ArrayList<>(deduped.values());
        list.sort(Comparator.comparingInt((Map<String, Object> m) -> -scorePlaceRelevance(qLower, m)));
        return list.size() > 8 ? new ArrayList<>(list.subList(0, 8)) : list;
    }

    private static int scorePlaceRelevance(String qLower, Map<String, Object> m) {
        String name = m.get("name") != null ? m.get("name").toString().toLowerCase(Locale.ROOT) : "";
        String fmt = m.get("formatted_address") != null ? m.get("formatted_address").toString().toLowerCase(Locale.ROOT) : "";
        int score = 0;
        if (name.equals(qLower)) score += 120;
        else if (name.startsWith(qLower)) score += 90;
        else if (name.contains(" " + qLower)) score += 65;
        else if (name.contains(qLower)) score += 35;
        else if (fmt.startsWith(qLower) || fmt.contains(" " + qLower)) score += 20;

        if (fmt.contains("shivamogga") || fmt.contains("shimoga") || fmt.contains("bhadravathi") || fmt.contains("tiptur")) {
            score += 45;
        } else if (fmt.contains("karnataka")) {
            score += 25;
        }
        return score;
    }

    private static String extractCityOrStateKey(String sub) {
        if (sub == null || sub.isBlank()) return "";
        String[] parts = sub.split(",");
        if (parts.length >= 2) {
            return parts[parts.length - 2].trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        }
        return sub.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String classifyTextCategory(String hint, String name) {
        String combined = ((hint != null ? hint : "") + " " + (name != null ? name : "")).toLowerCase(Locale.ROOT);
        if (combined.contains("bus stand") || combined.contains("bus_station") || combined.contains("bus stop") || combined.contains("junction") || combined.contains("railway")) {
            return "Transit / Station";
        }
        if (combined.contains("college") || combined.contains("university") || combined.contains("institute") || combined.contains("school")) {
            return "Education / Campus";
        }
        if (combined.contains("road") || combined.contains("street") || combined.contains("circle") || combined.contains("cross")) {
            return "Road / Landmark";
        }
        if (combined.contains("hospital") || combined.contains("mall") || combined.contains("temple")) {
            return "Landmark";
        }
        return "Place / Address";
    }

    private static String classifyTextIcon(String hint, String name) {
        String cat = classifyTextCategory(hint, name);
        if (cat.startsWith("Transit")) return "transit";
        if (cat.startsWith("Education")) return "education";
        if (cat.startsWith("Road")) return "road";
        return "pin";
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> autocompletePlaces(String query) {
        Object preds = autocompletePlacesWithStatus(query).get("predictions");
        return (preds instanceof List<?> list) ? (List<Map<String, Object>>) list : List.of();
    }

    /**
     * Resolves a Google place_id, ArcGIS magicKey token, or osm:lat,lon to exact coordinates and address.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> getPlaceCoordinates(String placeId) {
        if (placeId == null || placeId.isBlank()) return null;
        if (placeId.startsWith("osm:") || placeId.startsWith("photon:")) {
            String rawCoords = placeId.substring(placeId.indexOf(':') + 1);
            String[] parts = rawCoords.split(",");
            if (parts.length == 2) {
                return Map.of(
                        "latitude", Double.parseDouble(parts[0].trim()),
                        "longitude", Double.parseDouble(parts[1].trim()),
                        "source", placeId.startsWith("photon:") ? "photon" : "osm"
                );
            }
        }
        if (placeId.startsWith("arcgis:")) {
            String payload = placeId.substring(7);
            int dotIdx = payload.indexOf('.');
            if (dotIdx > 0) {
                try {
                    String magicKey = new String(Base64.getUrlDecoder().decode(payload.substring(0, dotIdx)), StandardCharsets.UTF_8);
                    String text = new String(Base64.getUrlDecoder().decode(payload.substring(dotIdx + 1)), StandardCharsets.UTF_8);
                    String url = "https://geocode.arcgis.com/arcgis/rest/services/World/GeocodeServer/findAddressCandidates"
                            + "?SingleLine=" + URLEncoder.encode(text, StandardCharsets.UTF_8)
                            + "&magicKey=" + URLEncoder.encode(magicKey, StandardCharsets.UTF_8)
                            + "&countryCode=IND&outFields=PlaceName,Place_addr,Type,City,Region&maxLocations=1&f=json";
                    HttpRequest req = HttpRequest.newBuilder()
                            .uri(URI.create(url))
                            .timeout(Duration.ofMillis(4000))
                            .header("Accept", "application/json")
                            .GET()
                            .build();
                    HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                    if (resp.statusCode() == 200 && resp.body() != null) {
                        Map<String, Object> parsed = jsonParser.parseMap(resp.body());
                        if (parsed.get("candidates") instanceof List<?> cands && !cands.isEmpty()
                                && cands.get(0) instanceof Map<?, ?> c0
                                && c0.get("location") instanceof Map<?, ?> loc) {
                            Object xObj = loc.get("x");
                            Object yObj = loc.get("y");
                            if (xObj instanceof Number lonN && yObj instanceof Number latN) {
                                Map<?, ?> attrs = c0.get("attributes") instanceof Map<?, ?> a ? a : Map.of();
                                String placeName = attrs.get("PlaceName") != null && !attrs.get("PlaceName").toString().isBlank()
                                        ? attrs.get("PlaceName").toString()
                                        : (c0.get("address") != null ? c0.get("address").toString() : text);
                                String placeAddr = attrs.get("Place_addr") != null && !attrs.get("Place_addr").toString().isBlank()
                                        ? attrs.get("Place_addr").toString()
                                        : (c0.get("address") != null ? c0.get("address").toString() : text);
                                Map<String, Object> out = new LinkedHashMap<>();
                                out.put("place_id", placeId);
                                out.put("name", placeName);
                                out.put("formatted_address", placeAddr);
                                out.put("latitude", latN.doubleValue());
                                out.put("longitude", lonN.doubleValue());
                                out.put("category", attrs.get("Type") != null ? attrs.get("Type").toString() : "Place");
                                out.put("source", "arcgis");
                                return out;
                            }
                        }
                    }
                } catch (Exception e) {
                    System.err.println("[ArcGISPlaceDetails notice]: " + e.getMessage());
                }
            }
            return null;
        }
        if (!isGoogleApiConfigured()) return null;
        try {
            String encodedId = URLEncoder.encode(placeId, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://places.googleapis.com/v1/places/" + encodedId))
                    .timeout(Duration.ofMillis(4000))
                    .header("X-Goog-Api-Key", getApiKey())
                    .header("X-Goog-FieldMask", "id,displayName,formattedAddress,location")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200 && resp.body() != null) {
                Map<String, Object> parsed = jsonParser.parseMap(resp.body());
                if (parsed.get("location") instanceof Map<?, ?> locMap) {
                    Object latObj = locMap.get("latitude");
                    Object lonObj = locMap.get("longitude");
                    if (latObj instanceof Number latN && lonObj instanceof Number lonN) {
                        String name = null;
                        if (parsed.get("displayName") instanceof Map<?, ?> dn && dn.get("text") != null) {
                            name = dn.get("text").toString();
                        }
                        Map<String, Object> out = new LinkedHashMap<>();
                        out.put("place_id", placeId);
                        out.put("name", name != null ? name : parsed.get("formattedAddress"));
                        out.put("formatted_address", parsed.get("formattedAddress"));
                        out.put("latitude", latN.doubleValue());
                        out.put("longitude", lonN.doubleValue());
                        out.put("source", "google_places");
                        return out;
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[GooglePlaceDetails notice]: " + e.getMessage());
        }
        return null;
    }

    private double parseDurationSeconds(String durStr) {
        if (durStr == null) return 0.0;
        String clean = durStr.trim().replace("s", "");
        try {
            return Double.parseDouble(clean);
        } catch (Exception e) {
            return 0.0;
        }
    }

    /**
     * Decodes a Google Encoded Polyline string into [lat, lon] coordinate pairs.
     */
    public List<double[]> decodePolyline(String encoded) {
        List<double[]> poly = new ArrayList<>();
        if (encoded == null || encoded.isEmpty()) return poly;
        int index = 0, len = encoded.length();
        int lat = 0, lng = 0;

        while (index < len) {
            int b, shift = 0, result = 0;
            do {
                b = encoded.charAt(index++) - 63;
                result |= (b & 0x1f) << shift;
                shift += 5;
            } while (b >= 0x20 && index < len);
            int dlat = ((result & 1) != 0 ? ~(result >> 1) : (result >> 1));
            lat += dlat;

            shift = 0;
            result = 0;
            while (index < len) {
                b = encoded.charAt(index++) - 63;
                result |= (b & 0x1f) << shift;
                shift += 5;
                if (b < 0x20) break;
            }
            int dlng = ((result & 1) != 0 ? ~(result >> 1) : (result >> 1));
            lng += dlng;

            poly.add(new double[]{lat / 1E5, lng / 1E5});
        }
        return poly;
    }

    private double round1(double v) {
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}

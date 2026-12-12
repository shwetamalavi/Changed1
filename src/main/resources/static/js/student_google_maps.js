/**
 * TRANSITX Student Google Maps-Style Dynamic Location, Destination & Nearby Bus Engine
 * - Independent "Your Location" (GPS + Reverse Geocoding + Autocomplete) and "Your Destination" (Autocomplete + Map Pin)
 * - Zero automatic route or starting-stop selection from database on load
 * - Google Maps / Leaflet interactive map with Start marker, Destination marker, Route polyline, and Live Nearby Buses
 * - Uses backend /api/student/places/*, /api/geocode/reverse, /api/student/directions, and /api/student/nearby-buses
 * - Never exposes API keys or admin credentials in frontend code
 */
(function () {
    'use strict';

    const DEFAULT_CENTER = { lat: 13.9299, lon: 75.5681 }; // Shivamogga / PESITM region fallback view
    const RECALC_MIN_INTERVAL_MS = 4500;
    const RECALC_MIN_DISTANCE_KM = 0.035;

    const state = {
        mode: 'none', // 'google' | 'leaflet'
        mapInstance: null,
        startMarker: null,
        destMarker: null,
        busMarker: null,
        busAccuracyCircle: null,
        busMarkerRafId: null,
        busAnimatedPos: null,
        isFollowingBus: true,
        lastAppliedBusTripKey: null,
        lastAppliedUpdatedAtMs: 0,
        busRouteLine: null,
        busRouteOutlineLine: null,
        nextStopSegmentLine: null,
        nextStopOutlineLine: null,
        nextStopCoords: null,
        baseTileLayer: null,
        mapType: 'default',
        routeStopMarkers: [],
        routeStopsData: [],
        routeNextStopId: null,
        routePolyCoords: null,
        nearbyBusMarkers: [],
        nearbyBusMarkerMap: new Map(),
        fleetMarkers: new Map(),
        googleInfoWindow: null,
        lastNearbyBuses: [],
        studentCircle: null,
        journeyRouteLine: null,
        dynamicRouteLine: null,
        watchId: null,
        studentGps: null,          // { latitude, longitude, accuracy, timestampMs }
        startLocation: null,       // { name, subtitle, latitude, longitude, source, accuracy }
        selectedDestination: null, // { name, subtitle, latitude, longitude, source }
        lastBusGps: null,
        selectedTrackedBusId: null,
        lastRouteFetchMs: 0,
        lastRoutedBusPos: null,
        searchTimers: { start: null, dest: null },
        kbIndex: { start: -1, dest: -1 },
        dropdownItems: { start: [], dest: [] },
        routeRecalcInFlight: false,
        nearbySearchInFlight: false
    };

    window.STUDENT_GPS = null;

    function haversineKm(lat1, lon1, lat2, lon2) {
        const R = 6371.0;
        const dLat = (lat2 - lat1) * Math.PI / 180;
        const dLon = (lon2 - lon1) * Math.PI / 180;
        const a = Math.sin(dLat / 2) ** 2
            + Math.cos(lat1 * Math.PI / 180) * Math.cos(lat2 * Math.PI / 180) * Math.sin(dLon / 2) ** 2;
        return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    function escapeHtmlSafe(str) {
        if (str == null) return '';
        return String(str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;');
    }

    function setJourneyHint(message, level = 'info') {
        const el = document.getElementById('journeyLocationHint');
        if (!el) return;
        if (!message) {
            el.className = 'gm-journey-hint';
            el.innerHTML = '';
            return;
        }
        const icon = level === 'success'
            ? '<i class="fa-solid fa-circle-check"></i>'
            : (level === 'error' ? '<i class="fa-solid fa-triangle-exclamation"></i>' : '<i class="fa-solid fa-circle-info"></i>');
        el.className = `gm-journey-hint ${level}`;
        el.innerHTML = `${icon} <span>${escapeHtmlSafe(message)}</span>`;
    }

    function updateStudentGpsBanner(text, level) {
        const el = document.getElementById('studentGpsStatusText');
        const dot = document.getElementById('studentGpsDot');
        if (el) el.innerText = text;
        if (dot) {
            dot.style.background = level === 'ok' ? '#16a34a' : (level === 'warn' ? '#d97706' : (level === 'error' ? '#dc2626' : '#64748b'));
        }
    }

    function updateDynamicMetricsUI({ destName, distText, etaText, remainingText, sourceText }) {
        const elDest = document.getElementById('navDestName');
        const elDist = document.getElementById('navDistKm');
        const elEta = document.getElementById('navEtaTime');
        const elRem = document.getElementById('navRemainingTime');
        const elSrc = document.getElementById('navEngineBadge');
        if (elDest && destName != null) elDest.innerText = destName;
        if (elDist && distText != null) elDist.innerText = distText;
        if (elEta && etaText != null) elEta.innerText = etaText;
        if (elRem && remainingText != null) elRem.innerText = remainingText;
        if (elSrc && sourceText != null) elSrc.innerText = sourceText;
    }

    function updateClearButtons() {
        const startInput = document.getElementById('yourLocationInput');
        const destInput = document.getElementById('yourDestinationInput');
        const btnClearStart = document.getElementById('btnClearYourLocation');
        const btnClearDest = document.getElementById('btnClearYourDestination');
        if (btnClearStart) {
            btnClearStart.style.display = (startInput && startInput.value.trim().length > 0) ? 'flex' : 'none';
        }
        if (btnClearDest) {
            btnClearDest.style.display = (destInput && destInput.value.trim().length > 0) ? 'flex' : 'none';
        }
    }

    // ------------------------------------------------------------------
    // 1. Initialize Interactive Map (Google Maps OR Leaflet)
    // ------------------------------------------------------------------
    const PASTEL_GMAPS_STYLES = [
        { elementType: 'geometry', stylers: [{ color: '#f6f4ee' }] },
        { elementType: 'labels.text.fill', stylers: [{ color: '#334155' }] },
        { elementType: 'labels.text.stroke', stylers: [{ color: '#ffffff' }] },
        { featureType: 'poi.park', elementType: 'geometry', stylers: [{ color: '#cdeac9' }] },
        { featureType: 'poi.school', elementType: 'geometry', stylers: [{ color: '#d7eed2' }] },
        { featureType: 'road.highway', elementType: 'geometry', stylers: [{ color: '#f7c8c0' }] },
        { featureType: 'road.arterial', elementType: 'geometry', stylers: [{ color: '#ffffff' }] },
        { featureType: 'road.local', elementType: 'geometry', stylers: [{ color: '#fbfaf6' }] },
        { featureType: 'water', elementType: 'geometry', stylers: [{ color: '#cfe4f7' }] }
    ];

    const MAP_TYPE_STORAGE_KEY = 'transitx_student_map_type';

    function normalizeMapType(typeName) {
        const val = String(typeName || '').toLowerCase().trim();
        return (val === 'satellite' || val === 'terrain') ? val : 'default';
    }

    function getSavedTransitMapType() {
        try {
            return normalizeMapType(window.localStorage ? window.localStorage.getItem(MAP_TYPE_STORAGE_KEY) : 'default');
        } catch (e) {
            return 'default';
        }
    }

    function saveTransitMapType(typeName) {
        try {
            if (window.localStorage) {
                window.localStorage.setItem(MAP_TYPE_STORAGE_KEY, normalizeMapType(typeName));
            }
        } catch (e) {}
    }

    function createTransitLeafletTileLayer(typeName) {
        const norm = normalizeMapType(typeName);
        if (norm === 'satellite') {
            return L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}', {
                maxZoom: 18,
                attribution: 'Tiles © Esri — Source: Esri, Maxar, Earthstar Geographics, and the GIS User Community'
            });
        }
        if (norm === 'terrain') {
            return L.tileLayer('https://{s}.tile.opentopomap.org/{z}/{x}/{y}.png', {
                subdomains: ['a', 'b', 'c'],
                maxNativeZoom: 17,
                maxZoom: 19,
                attribution: 'Map data: © OpenStreetMap contributors, SRTM | Map style: © OpenTopoMap (CC-BY-SA)'
            });
        }
        return L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
            maxZoom: 19,
            attribution: '© OpenStreetMap contributors'
        });
    }

    window.normalizeTransitMapType = normalizeMapType;
    window.getSavedTransitMapType = getSavedTransitMapType;
    window.saveTransitMapType = saveTransitMapType;
    window.createTransitLeafletTileLayer = createTransitLeafletTileLayer;

    function toGoogleMapTypeId(typeName) {
        const norm = normalizeMapType(typeName);
        if (norm === 'satellite') return 'satellite';
        if (norm === 'terrain') return 'terrain';
        return 'roadmap';
    }

    function applyMapTypeClassToEl(el, typeName) {
        if (!el) return;
        const norm = normalizeMapType(typeName);
        el.classList.remove('tx-map-type-default', 'tx-map-type-satellite', 'tx-map-type-terrain');
        el.classList.add(`tx-map-type-${norm}`);
        el.setAttribute('data-map-type', norm);
    }

    function initInteractiveMap() {
        const container = document.getElementById('studentInteractiveMap');
        if (!container || state.mapInstance) return;

        state.mapType = getSavedTransitMapType();
        applyMapTypeClassToEl(container, state.mapType);

        const hasGoogle = Boolean(window.google && window.google.maps && window.google.maps.Map);
        const engineBadge = document.getElementById('mapEngineModeBadge');

        if (hasGoogle) {
            state.mode = 'google';
            state.mapInstance = new window.google.maps.Map(container, {
                center: { lat: DEFAULT_CENTER.lat, lng: DEFAULT_CENTER.lon },
                zoom: 12,
                zoomControl: false,
                mapTypeControl: false,
                streetViewControl: false,
                fullscreenControl: false,
                mapTypeId: toGoogleMapTypeId(state.mapType),
                styles: state.mapType === 'default' ? PASTEL_GMAPS_STYLES : []
            });
            state.mapInstance.addListener('click', (evt) => {
                if (!evt || !evt.latLng) return;
                handleMapPinDestination(evt.latLng.lat(), evt.latLng.lng());
            });
            state.mapInstance.addListener('dragstart', () => {
                if (state.isFollowingBus) {
                    setInteractiveFollowBus(false);
                }
            });
            if (engineBadge) engineBadge.innerText = 'Google Maps Live';
        } else if (typeof L !== 'undefined') {
            state.mode = 'leaflet';
            const lMap = L.map(container, { zoomControl: false, attributionControl: true }).setView([DEFAULT_CENTER.lat, DEFAULT_CENTER.lon], 12);
            state.baseTileLayer = createTransitLeafletTileLayer(state.mapType).addTo(lMap);

            lMap.on('click', (evt) => {
                if (!evt || !evt.latlng) return;
                handleMapPinDestination(evt.latlng.lat, evt.latlng.lng);
            });
            lMap.on('dragstart', () => {
                if (state.isFollowingBus) {
                    setInteractiveFollowBus(false);
                }
            });
            state.mapInstance = lMap;
            if (engineBadge) engineBadge.innerText = 'Interactive Map';
        }

        if (state.startLocation) renderStartMarker();
        if (state.selectedDestination) renderDestinationMarker();
        if (state.routePolyCoords || (state.routeStopsData && state.routeStopsData.length)) {
            renderInteractiveRouteOverlay();
        }
        if (state.lastBusGps) renderBusMarker();
    }

    async function handleMapPinDestination(lat, lon) {
        const fallbackLabel = `Pinned Location (${lat.toFixed(4)}, ${lon.toFixed(4)})`;
        setDestinationLocation({
            name: fallbackLabel,
            subtitle: 'Pinned on map',
            latitude: lat,
            longitude: lon,
            source: 'map_pin'
        });

        try {
            const resp = await fetch(`/api/geocode/reverse?lat=${encodeURIComponent(lat)}&lon=${encodeURIComponent(lon)}`);
            if (resp.ok) {
                const geo = await resp.json();
                const readable = geo.short_name || geo.full_address;
                if (readable && state.selectedDestination &&
                    Math.abs(state.selectedDestination.latitude - lat) < 0.0005 &&
                    Math.abs(state.selectedDestination.longitude - lon) < 0.0005) {
                    setDestinationLocation({
                        name: readable,
                        subtitle: geo.full_address || 'Pinned on map',
                        latitude: lat,
                        longitude: lon,
                        source: 'map_pin'
                    });
                }
            }
        } catch (e) {
            // Keep coordinate label if offline
        }
    }

    // ------------------------------------------------------------------
    // 2. "Use My Current Location" — Mobile GPS + Reverse Geocoding
    // ------------------------------------------------------------------
    function useMyCurrentLocation() {
        if (!('geolocation' in navigator)) {
            const msg = 'Geolocation is not supported by this browser.';
            updateStudentGpsBanner(msg, 'error');
            setJourneyHint(msg, 'error');
            return;
        }
        if (!window.isSecureContext && window.location.hostname !== 'localhost' && window.location.hostname !== '127.0.0.1') {
            const msg = 'Mobile GPS requires HTTPS. Please open the secure HTTPS link.';
            updateStudentGpsBanner(msg, 'error');
            setJourneyHint(msg, 'error');
            return;
        }

        const btn = document.getElementById('btnUseCurrentLocation');
        const startInput = document.getElementById('yourLocationInput');
        if (btn) {
            btn.disabled = true;
            btn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> <span>Locating...</span>';
        }
        updateStudentGpsBanner('Requesting mobile GPS permission...', 'warn');
        setJourneyHint('Detecting your current GPS location...', 'info');

        const finishBtn = () => {
            if (btn) {
                btn.disabled = false;
                btn.innerHTML = '<i class="fa-solid fa-location-crosshairs"></i> <span>Use My Current Location</span>';
            }
        };

        navigator.geolocation.getCurrentPosition(
            async (pos) => {
                finishBtn();
                if (!pos || !pos.coords) return;
                const lat = pos.coords.latitude;
                const lon = pos.coords.longitude;
                const acc = Math.round(pos.coords.accuracy || 25);
                if (!Number.isFinite(lat) || !Number.isFinite(lon)) return;

                state.studentGps = {
                    latitude: lat,
                    longitude: lon,
                    accuracy: acc,
                    timestampMs: pos.timestamp || Date.now()
                };
                window.STUDENT_GPS = state.studentGps;

                let label = `Current Location (${lat.toFixed(5)}, ${lon.toFixed(5)})`;
                let subtitle = `GPS ±${acc}m`;
                let geocoderOnline = true;

                try {
                    const resp = await fetch(`/api/geocode/reverse?lat=${encodeURIComponent(lat)}&lon=${encodeURIComponent(lon)}`);
                    if (resp.ok) {
                        const geo = await resp.json();
                        if (geo && geo.success) {
                            geocoderOnline = geo.geocoder_reachable !== false;
                            const addr = geo.short_name || geo.full_address;
                            if (addr) label = addr;
                            if (geo.full_address) subtitle = `${geo.full_address} (GPS ±${acc}m)`;
                        }
                    } else {
                        geocoderOnline = false;
                    }
                } catch (e) {
                    geocoderOnline = false;
                }

                setStartLocation({
                    name: label,
                    subtitle,
                    latitude: lat,
                    longitude: lon,
                    source: 'gps',
                    accuracy: acc
                });

                if (startInput) startInput.value = label;
                updateClearButtons();
                updateStudentGpsBanner(`Your GPS: ${label} (±${acc}m)`, 'ok');
                setJourneyHint(
                    geocoderOnline
                        ? `Current location detected: ${label} (±${acc}m)`
                        : `GPS detected (${lat.toFixed(5)}, ${lon.toFixed(5)}, ±${acc}m). Address lookup unavailable offline.`,
                    geocoderOnline ? 'success' : 'info'
                );

                startBackgroundStudentWatch();
            },
            (err) => {
                finishBtn();
                let msg = 'Unable to get your current GPS location.';
                if (err && err.code === 1) {
                    msg = 'Location permission denied. Allow Location access in your browser settings, or type your starting location manually.';
                } else if (err && err.code === 2) {
                    msg = 'Device GPS signal is unavailable. Enable GPS / Precise Location or type your starting location manually.';
                } else if (err && err.code === 3) {
                    msg = 'GPS location timed out. Move near a window/outdoors and tap "Use My Current Location" again, or type manually.';
                }
                updateStudentGpsBanner(msg, 'error');
                setJourneyHint(msg, 'error');
            },
            { enableHighAccuracy: true, timeout: 15000, maximumAge: 0 }
        );
    }

    function startBackgroundStudentWatch() {
        if (!('geolocation' in navigator)) return;
        if (state.watchId != null) {
            navigator.geolocation.clearWatch(state.watchId);
        }
        state.watchId = navigator.geolocation.watchPosition(
            (pos) => {
                if (!pos || !pos.coords) return;
                const lat = pos.coords.latitude;
                const lon = pos.coords.longitude;
                const acc = Math.round(pos.coords.accuracy || 25);
                if (!Number.isFinite(lat) || !Number.isFinite(lon)) return;
                state.studentGps = {
                    latitude: lat,
                    longitude: lon,
                    accuracy: acc,
                    timestampMs: pos.timestamp || Date.now()
                };
                window.STUDENT_GPS = state.studentGps;
                if (state.startLocation && state.startLocation.source === 'gps') {
                    state.startLocation.latitude = lat;
                    state.startLocation.longitude = lon;
                    state.startLocation.accuracy = acc;
                    renderStartMarker();
                }
            },
            () => {},
            { enableHighAccuracy: true, timeout: 20000, maximumAge: 5000 }
        );
    }

    // ------------------------------------------------------------------
    // 3. Start & Destination State + Markers + Point-to-Point Route
    // ------------------------------------------------------------------
    function setStartLocation(loc) {
        if (!loc || !Number.isFinite(Number(loc.latitude)) || !Number.isFinite(Number(loc.longitude))) return;
        const displayAddr = loc.formatted_address || loc.name || 'Your Location';
        state.startLocation = {
            name: loc.name || displayAddr,
            formatted_address: displayAddr,
            subtitle: loc.subtitle || '',
            latitude: Number(loc.latitude),
            longitude: Number(loc.longitude),
            source: loc.source || 'search',
            accuracy: loc.accuracy != null ? Number(loc.accuracy) : 25
        };
        const input = document.getElementById('yourLocationInput');
        if (input) input.value = displayAddr;
        updateClearButtons();
        renderStartMarker();

        if (state.selectedDestination) {
            drawStartToDestRoute();
            fitAllNavBounds();
        } else {
            centerOnStartLocation();
        }
    }

    function setDestinationLocation(dest) {
        if (!dest || !Number.isFinite(Number(dest.latitude)) || !Number.isFinite(Number(dest.longitude))) return;
        const displayAddr = dest.formatted_address || dest.name || 'Your Destination';
        state.selectedDestination = {
            name: dest.name || displayAddr,
            formatted_address: displayAddr,
            subtitle: dest.subtitle || '',
            latitude: Number(dest.latitude),
            longitude: Number(dest.longitude),
            source: dest.source || 'search'
        };
        const input = document.getElementById('yourDestinationInput');
        if (input) input.value = displayAddr;
        const badge = document.getElementById('navDestName');
        if (badge) badge.innerText = state.selectedDestination.name;

        updateClearButtons();
        renderDestinationMarker();

        if (state.startLocation) {
            drawStartToDestRoute();
            fitAllNavBounds();
        } else if (state.mapInstance) {
            if (state.mode === 'google') {
                state.mapInstance.panTo({ lat: state.selectedDestination.latitude, lng: state.selectedDestination.longitude });
                state.mapInstance.setZoom(14);
            } else {
                state.mapInstance.setView([state.selectedDestination.latitude, state.selectedDestination.longitude], 14);
            }
        }
    }

    function clearStartLocation() {
        state.startLocation = null;
        const input = document.getElementById('yourLocationInput');
        if (input) {
            input.value = '';
            input.focus();
        }
        const listEl = document.getElementById('yourLocationSuggestions');
        if (listEl) listEl.classList.remove('open');

        if (state.startMarker) {
            if (state.mode === 'google') state.startMarker.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.startMarker);
            state.startMarker = null;
        }
        if (state.studentCircle) {
            if (state.mode === 'google') state.studentCircle.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.studentCircle);
            state.studentCircle = null;
        }
        clearJourneyRoutePolyline();
        updateClearButtons();
        setJourneyHint('');
        if (!state.selectedDestination) {
            updateDynamicMetricsUI({ destName: 'Not selected yet', distText: '--', etaText: '--', remainingText: '--', sourceText: '--' });
        }
    }

    function clearDestinationLocation() {
        state.selectedDestination = null;
        state.lastRoutedBusPos = null;
        const input = document.getElementById('yourDestinationInput');
        if (input) {
            input.value = '';
            input.focus();
        }
        const listEl = document.getElementById('yourDestinationSuggestions');
        if (listEl) listEl.classList.remove('open');

        if (state.destMarker) {
            if (state.mode === 'google') state.destMarker.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.destMarker);
            state.destMarker = null;
        }
        clearJourneyRoutePolyline();
        clearDynamicRoutePolyline();
        updateClearButtons();
        updateDynamicMetricsUI({ destName: 'Not selected yet', distText: '--', etaText: '--', remainingText: '--', sourceText: '--' });
    }

    function swapStartAndDestination() {
        const swapBtn = document.getElementById('wmtSwapBtn');
        if (swapBtn) {
            swapBtn.classList.add('swap-spinning');
            setTimeout(() => swapBtn.classList.remove('swap-spinning'), 400);
        }

        const startInput = document.getElementById('yourLocationInput');
        const destInput = document.getElementById('yourDestinationInput');
        const prevStartText = startInput ? startInput.value : '';
        const prevDestText = destInput ? destInput.value : '';
        const prevStartObj = state.startLocation;
        const prevDestObj = state.selectedDestination;

        state.startLocation = prevDestObj ? { ...prevDestObj } : null;
        state.selectedDestination = prevStartObj ? { ...prevStartObj } : null;

        if (startInput) startInput.value = prevDestText;
        if (destInput) destInput.value = prevStartText;

        if (state.startMarker) {
            if (state.mode === 'google') state.startMarker.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.startMarker);
            state.startMarker = null;
        }
        if (state.studentCircle) {
            if (state.mode === 'google') state.studentCircle.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.studentCircle);
            state.studentCircle = null;
        }
        if (state.destMarker) {
            if (state.mode === 'google') state.destMarker.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.destMarker);
            state.destMarker = null;
        }

        if (state.startLocation) renderStartMarker();
        if (state.selectedDestination) {
            renderDestinationMarker();
            const badge = document.getElementById('navDestName');
            if (badge) badge.innerText = state.selectedDestination.name;
        } else {
            const badge = document.getElementById('navDestName');
            if (badge) badge.innerText = 'Not selected yet';
        }

        updateClearButtons();
        if (state.startLocation && state.selectedDestination) {
            drawStartToDestRoute();
            fitAllNavBounds();
        } else {
            clearJourneyRoutePolyline();
        }
        if (typeof window.showToast === 'function') {
            window.showToast('Swapped starting location and destination');
        }
    }

    function renderStartMarker() {
        if (!state.mapInstance || !state.startLocation) return;
        const { latitude: lat, longitude: lon, name, accuracy, source } = state.startLocation;
        const acc = accuracy || 25;

        if (state.mode === 'google') {
            const pos = { lat, lng: lon };
            if (!state.startMarker) {
                state.startMarker = new window.google.maps.Marker({
                    position: pos,
                    map: state.mapInstance,
                    title: `Start: ${name}`,
                    icon: {
                        path: window.google.maps.SymbolPath.CIRCLE,
                        scale: 9,
                        fillColor: '#2563eb',
                        fillOpacity: 1,
                        strokeColor: '#ffffff',
                        strokeWeight: 3
                    },
                    zIndex: 920
                });
            } else {
                state.startMarker.setPosition(pos);
                state.startMarker.setTitle(`Start: ${name}`);
            }
            if (source === 'gps') {
                if (!state.studentCircle) {
                    state.studentCircle = new window.google.maps.Circle({
                        map: state.mapInstance,
                        center: pos,
                        radius: Math.max(15, acc),
                        fillColor: '#3b82f6',
                        fillOpacity: 0.14,
                        strokeColor: '#2563eb',
                        strokeOpacity: 0.4,
                        strokeWeight: 1
                    });
                } else {
                    state.studentCircle.setCenter(pos);
                    state.studentCircle.setRadius(Math.max(15, acc));
                }
            }
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const ll = [lat, lon];
            const popupHtml = `<strong>Your Location (Start)</strong><br>${escapeHtmlSafe(name)}<br><small>${lat.toFixed(5)}, ${lon.toFixed(5)}</small>`;
            if (!state.startMarker) {
                const icon = L.divIcon({
                    className: 'student-gps-pin-wrap',
                    html: '<div style="width:20px;height:20px;border-radius:50%;background:#2563eb;border:3px solid #fff;box-shadow:0 0 0 5px rgba(37,99,235,0.28);"></div>',
                    iconSize: [22, 22],
                    iconAnchor: [11, 11]
                });
                state.startMarker = L.marker(ll, { icon, zIndexOffset: 920 }).addTo(state.mapInstance);
                state.startMarker.bindPopup(popupHtml);
            } else {
                state.startMarker.setLatLng(ll);
                state.startMarker.setPopupContent(popupHtml);
            }
            if (source === 'gps') {
                if (!state.studentCircle) {
                    state.studentCircle = L.circle(ll, {
                        radius: Math.max(15, acc),
                        color: '#2563eb',
                        fillColor: '#3b82f6',
                        fillOpacity: 0.14,
                        weight: 1
                    }).addTo(state.mapInstance);
                } else {
                    state.studentCircle.setLatLng(ll);
                    state.studentCircle.setRadius(Math.max(15, acc));
                }
            }
        }
    }

    function renderDestinationMarker() {
        if (!state.mapInstance || !state.selectedDestination) return;
        const d = state.selectedDestination;

        if (state.mode === 'google') {
            const pos = { lat: d.latitude, lng: d.longitude };
            if (!state.destMarker) {
                state.destMarker = new window.google.maps.Marker({
                    position: pos,
                    map: state.mapInstance,
                    title: `Destination: ${d.name}`,
                    zIndex: 950
                });
            } else {
                state.destMarker.setPosition(pos);
                state.destMarker.setTitle(`Destination: ${d.name}`);
            }
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const ll = [d.latitude, d.longitude];
            const popupHtml = `<strong>Your Destination</strong><br>${escapeHtmlSafe(d.name)}<br><small>${d.latitude.toFixed(5)}, ${d.longitude.toFixed(5)}</small>`;
            if (!state.destMarker) {
                const icon = L.divIcon({
                    className: 'custom-dest-div-icon',
                    html: '<div style="width:30px;height:30px;border-radius:50%;background:#16a34a;color:#fff;display:flex;align-items:center;justify-content:center;border:2.5px solid #fff;box-shadow:0 3px 8px rgba(0,0,0,0.32);"><i class="fa-solid fa-flag-checkered" style="font-size:13px;"></i></div>',
                    iconSize: [30, 30],
                    iconAnchor: [15, 30],
                    popupAnchor: [0, -28]
                });
                state.destMarker = L.marker(ll, { icon, zIndexOffset: 950 }).addTo(state.mapInstance);
                state.destMarker.bindPopup(popupHtml);
            } else {
                state.destMarker.setLatLng(ll);
                state.destMarker.setPopupContent(popupHtml);
            }
        }
    }

    function clearJourneyRoutePolyline() {
        if (!state.journeyRouteLine) return;
        if (state.mode === 'google') state.journeyRouteLine.setMap(null);
        else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.journeyRouteLine);
        state.journeyRouteLine = null;
    }

    function renderJourneyRoutePolyline(coordsLatLon) {
        if (!state.mapInstance || !Array.isArray(coordsLatLon) || coordsLatLon.length < 2) return;
        clearJourneyRoutePolyline();

        if (state.mode === 'google') {
            const path = coordsLatLon.map(pt => ({ lat: Number(pt[0]), lng: Number(pt[1]) }));
            state.journeyRouteLine = new window.google.maps.Polyline({
                path,
                geodesic: true,
                strokeColor: '#2563eb',
                strokeOpacity: 0.88,
                strokeWeight: 5
            });
            state.journeyRouteLine.setMap(state.mapInstance);
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const latLngs = coordsLatLon.map(pt => [Number(pt[0]), Number(pt[1])]);
            state.journeyRouteLine = L.polyline(latLngs, {
                color: '#2563eb',
                weight: 5,
                opacity: 0.88,
                lineCap: 'round'
            }).addTo(state.mapInstance);
        }
    }

    async function drawStartToDestRoute() {
        if (!state.startLocation || !state.selectedDestination) return;
        const s = state.startLocation;
        const d = state.selectedDestination;

        try {
            const url = `/api/student/directions?origin_lat=${encodeURIComponent(s.latitude)}&origin_lon=${encodeURIComponent(s.longitude)}`
                + `&dest_lat=${encodeURIComponent(d.latitude)}&dest_lon=${encodeURIComponent(d.longitude)}`;
            const resp = await fetch(url);
            const data = await resp.json();
            if (data && data.success && data.route_available && Array.isArray(data.route_geometry)) {
                renderJourneyRoutePolyline(data.route_geometry);
                const srcLabel = data.distance_source === 'google_routes_api'
                    ? 'Google Routes API'
                    : (data.distance_source === 'osrm_road' ? 'Road Routing (OSRM)' : 'Direct Estimate');
                updateDynamicMetricsUI({
                    destName: d.name,
                    distText: `${Number(data.distance_km).toFixed(2)} km`,
                    etaText: data.eta_text || '--',
                    remainingText: `${s.name} ➔ ${d.name}`,
                    sourceText: srcLabel
                });
            }
        } catch (e) {
            // Draw fallback straight dashed preview if offline
            renderJourneyRoutePolyline([[s.latitude, s.longitude], [d.latitude, d.longitude]]);
            const dist = haversineKm(s.latitude, s.longitude, d.latitude, d.longitude);
            updateDynamicMetricsUI({
                destName: d.name,
                distText: `~${dist.toFixed(2)} km`,
                etaText: `${Math.max(1, Math.round((dist / 30) * 60))} mins`,
                remainingText: 'Offline direct estimate',
                sourceText: 'Offline Fallback'
            });
        }
    }

    // ------------------------------------------------------------------
    // 4. Google Maps-Style Autocomplete for Both Start & Destination
    // ------------------------------------------------------------------
    function getCategoryIconHtml(iconType) {
        switch (iconType) {
            case 'bus_stop': return '<i class="fa-solid fa-bus"></i>';
            case 'transit': return '<i class="fa-solid fa-train-subway"></i>';
            case 'education': return '<i class="fa-solid fa-graduation-cap"></i>';
            case 'city': return '<i class="fa-solid fa-city"></i>';
            case 'road': return '<i class="fa-solid fa-road"></i>';
            default: return '<i class="fa-solid fa-location-dot"></i>';
        }
    }

    function highlightSuggestionAt(kind, listEl, idx) {
        const buttons = listEl.querySelectorAll('.gm-suggestion-item');
        buttons.forEach(b => b.classList.remove('kb-active'));
        if (idx >= 0 && idx < buttons.length) {
            state.kbIndex[kind] = idx;
            buttons[idx].classList.add('kb-active');
            buttons[idx].scrollIntoView({ block: 'nearest' });
        } else {
            state.kbIndex[kind] = -1;
        }
    }

    function initAutocompleteField(kind) {
        const isStart = kind === 'start';
        const input = document.getElementById(isStart ? 'yourLocationInput' : 'yourDestinationInput');
        const listEl = document.getElementById(isStart ? 'yourLocationSuggestions' : 'yourDestinationSuggestions');
        if (!input || !listEl) return;

        input.addEventListener('focus', () => {
            // Keep input + dropdown visible above the mobile soft keyboard
            if (window.innerWidth <= 768) {
                setTimeout(() => {
                    input.scrollIntoView({ behavior: 'smooth', block: 'start' });
                }, 150);
            }
            if (listEl.innerHTML.trim() && input.value.trim().length >= 2) {
                const existing = isStart ? state.startLocation : state.selectedDestination;
                if (!existing) {
                    listEl.classList.add('open');
                }
            }
        });

        input.addEventListener('input', () => {
            updateClearButtons();
            state.kbIndex[kind] = -1;
            // Clear stored coordinates when user edits text so stale coords are never reused
            if (isStart) {
                state.startLocation = null;
            } else {
                state.selectedDestination = null;
            }

            const q = input.value.trim();
            if (state.searchTimers[kind]) clearTimeout(state.searchTimers[kind]);
            if (q.length < 2) {
                listEl.classList.remove('open');
                listEl.innerHTML = '';
                state.dropdownItems[kind] = [];
                return;
            }
            state.searchTimers[kind] = setTimeout(() => fetchPlaceSuggestions(kind, q), 240);
        });

        input.addEventListener('keydown', (e) => {
            const buttons = listEl.querySelectorAll('.gm-suggestion-item');
            if (e.key === 'ArrowDown' && buttons.length > 0) {
                e.preventDefault();
                listEl.classList.add('open');
                const next = (state.kbIndex[kind] + 1) % buttons.length;
                highlightSuggestionAt(kind, listEl, next);
            } else if (e.key === 'ArrowUp' && buttons.length > 0) {
                e.preventDefault();
                const prev = state.kbIndex[kind] <= 0 ? buttons.length - 1 : state.kbIndex[kind] - 1;
                highlightSuggestionAt(kind, listEl, prev);
            } else if (e.key === 'Enter') {
                e.preventDefault();
                // Select ONLY if the student explicitly highlighted a suggestion with arrow keys
                if (state.kbIndex[kind] >= 0 && buttons[state.kbIndex[kind]]) {
                    buttons[state.kbIndex[kind]].click();
                } else if (input.value.trim().length >= 2) {
                    fetchPlaceSuggestions(kind, input.value.trim());
                }
            } else if (e.key === 'Escape') {
                listEl.classList.remove('open');
            }
        });

        document.addEventListener('click', (e) => {
            if (!input.contains(e.target) && !listEl.contains(e.target)) {
                listEl.classList.remove('open');
            }
        });
    }

    async function fetchPlaceSuggestions(kind, query) {
        const isStart = kind === 'start';
        const listEl = document.getElementById(isStart ? 'yourLocationSuggestions' : 'yourDestinationSuggestions');
        if (!listEl) return;

        listEl.innerHTML = '<div class="p-3 small text-muted"><i class="fa-solid fa-spinner fa-spin me-1"></i> Searching places...</div>';
        listEl.classList.add('open');
        state.kbIndex[kind] = -1;

        try {
            const resp = await fetch(`/api/student/places/autocomplete?q=${encodeURIComponent(query)}`);
            if (!resp.ok) throw new Error('HTTP ' + resp.status);
            const data = await resp.json();

            const generalPlaces = (data && data.success && Array.isArray(data.general_places))
                ? data.general_places
                : ((data && data.success && Array.isArray(data.predictions)) ? data.predictions : []);
            const busStops = (data && data.success && Array.isArray(data.bus_stops)) ? data.bus_stops : [];
            const shownStops = busStops.slice(0, 5);
            const shownGeneral = generalPlaces.slice(0, 6);
            const allItems = [...shownStops, ...shownGeneral];
            state.dropdownItems[kind] = allItems;

            if (allItems.length === 0) {
                const msg = data && data.geocoding_available === false
                    ? 'Location search service is unreachable (check internet connection).'
                    : 'No matching places found. Try typing a city, town, area, or landmark name.';
                listEl.innerHTML = `<div class="p-3 small text-muted">${escapeHtmlSafe(msg)}</div>`;
                return;
            }

            const renderRow = (item, globalIdx, isStop) => {
                const iconType = item.icon_type || (isStop ? 'bus_stop' : 'pin');
                const catLabel = item.category || (isStop ? 'College Bus Stop' : 'Place');
                const addrLine = item.formatted_address || item.subtitle || item.description || '';
                return `
                    <button type="button" class="gm-suggestion-item" data-idx="${globalIdx}">
                        <span class="gm-sug-icon type-${escapeHtmlSafe(iconType)}">${getCategoryIconHtml(iconType)}</span>
                        <span class="gm-sug-body">
                            <span class="gm-sug-title-row">
                                <span class="wmt-stop-opt-title">${escapeHtmlSafe(item.name)}</span>
                                <span class="gm-sug-cat-pill ${isStop ? 'is-stop' : ''}">${escapeHtmlSafe(catLabel)}</span>
                            </span>
                            <span class="wmt-stop-opt-sub d-block" style="white-space:normal; line-height:1.3;">${escapeHtmlSafe(addrLine)}</span>
                        </span>
                    </button>
                `;
            };

            let html = '';
            let globalIdx = 0;
            if (shownStops.length > 0) {
                html += `<div class="wmt-stop-group-hdr">Saved College Bus Stops (Database)</div>`;
                shownStops.forEach((item) => {
                    html += renderRow(item, globalIdx++, true);
                });
            }
            if (shownGeneral.length > 0) {
                html += `<div class="wmt-stop-group-hdr">Places &amp; Addresses</div>`;
                shownGeneral.forEach((item) => {
                    html += renderRow(item, globalIdx++, false);
                });
            }
            listEl.innerHTML = html;

            listEl.querySelectorAll('.gm-suggestion-item').forEach((btn) => {
                btn.addEventListener('mousedown', (ev) => {
                    // Prevent input blur before mobile/desktop tap completes
                    ev.preventDefault();
                });
                btn.addEventListener('click', (ev) => {
                    ev.stopPropagation();
                    const idx = parseInt(btn.getAttribute('data-idx'), 10);
                    pickPlaceSuggestion(kind, state.dropdownItems[kind][idx]);
                });
            });
        } catch (err) {
            listEl.innerHTML = '<div class="p-3 small text-danger">Unable to search locations right now. Check internet connection or tap on the map.</div>';
        }
    }

    async function resolvePredictionCoordinates(item) {
        if (!item) return null;
        let lat = item.latitude != null ? parseFloat(item.latitude) : NaN;
        let lon = item.longitude != null ? parseFloat(item.longitude) : NaN;
        let resolvedName = item.name || item.description || 'Selected Location';
        let formattedAddress = item.formatted_address || item.description || (item.subtitle ? `${resolvedName}, ${item.subtitle}` : resolvedName);

        if ((!Number.isFinite(lat) || !Number.isFinite(lon)) && item.place_id) {
            const detResp = await fetch(`/api/student/places/details?place_id=${encodeURIComponent(item.place_id)}`);
            const det = await detResp.json();
            if (det && det.success) {
                lat = parseFloat(det.latitude);
                lon = parseFloat(det.longitude);
                if (det.name) resolvedName = det.name;
                if (det.formatted_address) formattedAddress = det.formatted_address;
            }
        }
        if (!Number.isFinite(lat) || !Number.isFinite(lon)) return null;
        return {
            name: resolvedName,
            formatted_address: formattedAddress,
            subtitle: item.subtitle || '',
            latitude: lat,
            longitude: lon,
            source: item.source || 'search'
        };
    }

    async function pickPlaceSuggestion(kind, item) {
        if (!item) return;
        const isStart = kind === 'start';
        const listEl = document.getElementById(isStart ? 'yourLocationSuggestions' : 'yourDestinationSuggestions');
        if (listEl) {
            listEl.classList.remove('open');
            listEl.innerHTML = '';
        }

        setJourneyHint(`Loading exact coordinates for ${item.name}...`, 'info');
        try {
            const resolved = await resolvePredictionCoordinates(item);
            if (!resolved) {
                setJourneyHint('Could not resolve coordinates for the selected place. Please choose another suggestion.', 'error');
                return;
            }
            if (isStart) {
                setStartLocation(resolved);
                setJourneyHint(`Starting location set: ${resolved.formatted_address}`, 'success');
            } else {
                setDestinationLocation(resolved);
                setJourneyHint(`Destination set: ${resolved.formatted_address}`, 'success');
            }
        } catch (e) {
            setJourneyHint('Failed to load coordinates for selected place. Check your internet connection.', 'error');
        }
    }

    // ------------------------------------------------------------------
    // 5. FIND NEARBY BUSES (Actual Driver GPS + Existing DB Routes)
    // ------------------------------------------------------------------
    async function findNearbyBuses(opts = {}) {
        const silentScroll = Boolean(opts && opts.silentScroll);
        if (state.nearbySearchInFlight) return;
        const btn = document.getElementById('btnFindNearbyBuses');
        const origHtml = '<i class="fa-solid fa-magnifying-glass-location"></i> FIND NEARBY BUSES';
        const container = document.getElementById('nearbyBusesResultsContainer');
        const summaryBadge = document.getElementById('nearbyBusesSummaryBadge');

        const startLoc = state.startLocation;
        if (!startLoc || !Number.isFinite(startLoc.latitude) || !Number.isFinite(startLoc.longitude)) {
            setJourneyHint('Please tap "Use My Current Location" or select a Starting Location from the suggestions list.', 'error');
            const startInput = document.getElementById('yourLocationInput');
            if (startInput) {
                startInput.focus();
                if (startInput.value.trim().length >= 2) {
                    fetchPlaceSuggestions('start', startInput.value.trim());
                }
            }
            return;
        }

        const destLoc = state.selectedDestination;
        if (!destLoc || !Number.isFinite(destLoc.latitude) || !Number.isFinite(destLoc.longitude)) {
            setJourneyHint('Please select a Destination from the suggestions list or tap a point on the map.', 'error');
            const destInput = document.getElementById('yourDestinationInput');
            if (destInput) {
                destInput.focus();
                if (destInput.value.trim().length >= 2) {
                    fetchPlaceSuggestions('dest', destInput.value.trim());
                }
            }
            return;
        }

        if (haversineKm(startLoc.latitude, startLoc.longitude, destLoc.latitude, destLoc.longitude) < 0.05) {
            setJourneyHint('Starting Location and Destination are the same. Choose a different destination.', 'error');
            return;
        }

        state.nearbySearchInFlight = true;
        if (btn) {
            btn.disabled = true;
            btn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> FINDING NEARBY BUSES...';
        }

        try {
            const url = `/api/student/nearby-buses?start_lat=${encodeURIComponent(startLoc.latitude)}`
                + `&start_lon=${encodeURIComponent(startLoc.longitude)}`
                + `&dest_lat=${encodeURIComponent(destLoc.latitude)}`
                + `&dest_lon=${encodeURIComponent(destLoc.longitude)}`
                + `&start_name=${encodeURIComponent(startLoc.name)}`
                + `&dest_name=${encodeURIComponent(destLoc.name)}`;

            const resp = await fetch(url, { cache: 'no-store' });
            const data = await resp.json();
            if (!resp.ok || !data || !data.success) {
                throw new Error((data && data.error) || 'Failed to search nearby buses');
            }

            // Render journey polyline between Start & Destination
            if (data.journey_route && data.journey_route.route_available && Array.isArray(data.journey_route.route_geometry)) {
                renderJourneyRoutePolyline(data.journey_route.route_geometry);
                updateDynamicMetricsUI({
                    destName: destLoc.name,
                    distText: `${Number(data.journey_route.distance_km).toFixed(2)} km`,
                    etaText: data.journey_route.eta_text || '--',
                    remainingText: `${startLoc.name} ➔ ${destLoc.name}`,
                    sourceText: data.journey_route.distance_source === 'google_routes_api' ? 'Google Routes API' : 'Road Routing'
                });
            }

            const buses = Array.isArray(data.suitable_buses) ? data.suitable_buses : [];
            state.lastNearbyBuses = buses;
            renderNearbyBusMarkers(buses);
            renderNearbyBusCards(buses, data);
            fitAllNavBounds(buses);

            const liveCount = Number(data.live_bus_count || 0);
            if (summaryBadge) {
                summaryBadge.className = liveCount > 0 ? 'badge badge-success' : (buses.length > 0 ? 'badge badge-warning' : 'badge badge-secondary');
                summaryBadge.innerText = buses.length === 0
                    ? '0 Buses Found'
                    : `${buses.length} Bus${buses.length === 1 ? '' : 'es'} (${liveCount} Live)`;
            }
            setJourneyHint(data.message || 'Search completed.', buses.length > 0 ? 'success' : 'info');

            const bannerText = document.getElementById('gpsStatusText');
            if (bannerText) {
                bannerText.innerText = data.message || `${buses.length} suitable bus(es) found.`;
            }

            if (!silentScroll) {
                const resultsSection = document.getElementById('nearbyBusesResultsSection');
                if (resultsSection) {
                    resultsSection.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
                }
            }
        } catch (err) {
            const msg = 'Unable to search nearby buses. Check your internet or server connection.';
            setJourneyHint(msg, 'error');
            if (container) {
                container.innerHTML = `<div class="alert alert-danger mb-0 small">${escapeHtmlSafe(msg)}</div>`;
            }
        } finally {
            state.nearbySearchInFlight = false;
            if (btn) {
                btn.disabled = false;
                btn.innerHTML = origHtml;
            }
        }
    }

    function buildLocationSnippetHtml(lat, lon, geo) {
        const coordsLine = `<span class="text-muted" style="font-size:0.74rem;">GPS: ${lat.toFixed(5)}, ${lon.toFixed(5)}</span>`;
        if (geo && (geo.short_name || geo.full_address)) {
            const headline = geo.short_name || geo.full_address;
            const fullLine = (geo.full_address && geo.full_address !== headline)
                ? `<div style="font-size:0.76rem; color:#475569; line-height:1.3;">${escapeHtmlSafe(geo.full_address)}</div>`
                : '';
            const stopLine = geo.nearest_stop_label
                ? `<div style="font-size:0.75rem; color:#1d4ed8; font-weight:600; margin-top:2px;"><i class="fa-solid fa-signs-post"></i> ${escapeHtmlSafe(geo.nearest_stop_label)}</div>`
                : '';
            return `<div style="margin:4px 0 3px 0; max-width:240px;">`
                + `<div style="font-size:0.82rem; font-weight:700; color:#dc2626;"><i class="fa-solid fa-location-dot"></i> ${escapeHtmlSafe(headline)}</div>`
                + fullLine + stopLine
                + `</div>${coordsLine}`;
        }
        return `<div style="margin:4px 0 2px 0; font-size:0.78rem; color:#334155;"><i class="fa-solid fa-spinner fa-spin"></i> Resolving current location...</div>${coordsLine}`;
    }

    function bindBusLocationPopup(marker, lat, lon, renderHtmlFn) {
        const resolver = window.LocationLabelResolver;
        const locKey = resolver ? resolver.makeKey(lat, lon) : `${lat.toFixed(4)},${lon.toFixed(4)}`;
        const cached = resolver ? resolver.getCached(lat, lon) : null;

        if (state.mode === 'google') {
            marker.__transitxLat = lat;
            marker.__transitxLon = lon;
            marker.__transitxRender = renderHtmlFn;
            if (!marker.__transitxClickBound) {
                marker.__transitxClickBound = true;
                marker.addListener('click', () => {
                    if (!state.googleInfoWindow) {
                        state.googleInfoWindow = new window.google.maps.InfoWindow();
                    }
                    const cLat = marker.__transitxLat;
                    const cLon = marker.__transitxLon;
                    const rFn = marker.__transitxRender;
                    const cGeo = resolver ? resolver.getCached(cLat, cLon) : null;
                    state.googleInfoWindow.setContent(rFn(cGeo));
                    state.googleInfoWindow.open(state.mapInstance, marker);
                    if (resolver && !cGeo) {
                        resolver.resolve(cLat, cLon).then((geo) => {
                            if (geo && marker.__transitxLat === cLat && marker.__transitxLon === cLon) {
                                state.googleInfoWindow.setContent(rFn(geo));
                            }
                        });
                    }
                });
            }
            return;
        }

        if (typeof L !== 'undefined' && marker) {
            marker.__transitxLat = lat;
            marker.__transitxLon = lon;
            marker.__transitxLocKey = locKey;
            marker.__transitxRender = renderHtmlFn;
            const html = renderHtmlFn(cached);
            if (!marker.getPopup()) {
                marker.bindPopup(html, { maxWidth: 270 });
                marker.on('popupopen', () => {
                    const pLat = marker.__transitxLat;
                    const pLon = marker.__transitxLon;
                    const pKey = marker.__transitxLocKey;
                    const pRender = marker.__transitxRender;
                    const cGeo = resolver ? resolver.getCached(pLat, pLon) : null;
                    if (pRender) {
                        marker.setPopupContent(pRender(cGeo));
                    }
                    if (!cGeo && resolver && pKey && pRender) {
                        resolver.resolve(pLat, pLon).then((geo) => {
                            if (geo && marker.__transitxLocKey === pKey && marker.isPopupOpen && marker.isPopupOpen()) {
                                marker.setPopupContent(marker.__transitxRender(geo));
                            }
                        });
                    }
                });
            } else if (marker.isPopupOpen && marker.isPopupOpen()) {
                marker.setPopupContent(html);
            }

            if (resolver && !cached && locKey) {
                resolver.resolve(lat, lon).then((geo) => {
                    if (geo && marker.__transitxLocKey === locKey && marker.__transitxRender && marker.isPopupOpen && marker.isPopupOpen()) {
                        marker.setPopupContent(marker.__transitxRender(geo));
                    }
                });
            }
        }
    }

    function clearNearbyBusMarkers() {
        state.nearbyBusMarkers.forEach(m => {
            if (state.mode === 'google') m.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(m);
        });
        state.nearbyBusMarkers = [];
        state.nearbyBusMarkerMap.clear();
    }

    function renderNearbyBusMarkers(buses) {
        if (!state.mapInstance || !Array.isArray(buses)) {
            clearNearbyBusMarkers();
            return;
        }

        const activeNearbyIds = new Set();
        buses.forEach(b => {
            // Strictly plot ONLY buses with fresh live driver GPS
            if (!b.is_live || b.bus_latitude == null || b.bus_longitude == null) return;
            // Avoid overlapping green marker if the dedicated red tracked busMarker is active for this bus
            if (state.busMarker && state.lastBusGps && Number(state.lastBusGps.busId) === Number(b.bus_id)) return;
            const busId = Number(b.bus_id);
            const bLat = Number(b.bus_latitude);
            const bLon = Number(b.bus_longitude);
            if (!Number.isFinite(bLat) || !Number.isFinite(bLon)) return;
            activeNearbyIds.add(busId);

            const makeNearbyHtml = (geo) => `
                <div style="font-family:inherit; min-width:190px; max-width:255px;">
                    <strong>${escapeHtmlSafe(b.bus_number)}</strong> — ${escapeHtmlSafe(b.bus_name || '')}<br>
                    <span style="font-size:0.78rem; color:#1e40af;">${escapeHtmlSafe(b.route_name || '--')}</span>
                    ${buildLocationSnippetHtml(bLat, bLon, geo)}
                    <div style="margin-top:3px; font-size:0.78rem;">
                        Distance: ${b.distance_km != null ? b.distance_km + ' km' : '--'} · ETA: <strong>${escapeHtmlSafe(b.eta_text || '--')}</strong>
                    </div>
                    <small class="text-success">Live GPS (${escapeHtmlSafe(b.time_ago || 'just now')})</small>
                    <div style="margin-top:5px;">
                        <a href="https://www.google.com/maps/search/?api=1&query=${bLat},${bLon}" target="_blank" style="font-size:0.75rem; font-weight:600; color:#1d4ed8;">Open in Google Maps</a>
                    </div>
                </div>`;

            const title = `${b.bus_number} · ${b.eta_text || 'Live'} (${b.distance_km != null ? b.distance_km + ' km' : ''})`;
            let mk = state.nearbyBusMarkerMap.get(busId);

            if (state.mode === 'google') {
                const pos = { lat: bLat, lng: bLon };
                if (!mk) {
                    mk = new window.google.maps.Marker({
                        position: pos,
                        map: state.mapInstance,
                        title,
                        icon: {
                            url: 'https://maps.google.com/mapfiles/ms/icons/bus.png',
                            scaledSize: new window.google.maps.Size(34, 34)
                        },
                        zIndex: 980
                    });
                    state.nearbyBusMarkerMap.set(busId, mk);
                    state.nearbyBusMarkers.push(mk);
                } else {
                    mk.setPosition(pos);
                    mk.setTitle(title);
                }
                bindBusLocationPopup(mk, bLat, bLon, makeNearbyHtml);
            } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
                if (!mk) {
                    const icon = L.divIcon({
                        className: 'custom-bus-div-icon',
                        html: '<div class="train-map-marker-pin" style="background:#16a34a;"><i class="fa-solid fa-bus"></i></div>',
                        iconSize: [38, 38],
                        iconAnchor: [19, 38],
                        popupAnchor: [0, -34]
                    });
                    mk = L.marker([bLat, bLon], { icon, zIndexOffset: 980 }).addTo(state.mapInstance);
                    state.nearbyBusMarkerMap.set(busId, mk);
                    state.nearbyBusMarkers.push(mk);
                } else {
                    mk.setLatLng([bLat, bLon]);
                }
                bindBusLocationPopup(mk, bLat, bLon, makeNearbyHtml);
            }
        });

        // Remove stale nearby markers that are no longer live or matched
        Array.from(state.nearbyBusMarkerMap.keys()).forEach((id) => {
            if (!activeNearbyIds.has(id)) {
                const old = state.nearbyBusMarkerMap.get(id);
                if (old) {
                    if (state.mode === 'google') old.setMap(null);
                    else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(old);
                    state.nearbyBusMarkers = state.nearbyBusMarkers.filter(m => m !== old);
                }
                state.nearbyBusMarkerMap.delete(id);
            }
        });
    }

    function renderNearbyBusCards(buses, meta) {
        const container = document.getElementById('nearbyBusesResultsContainer');
        if (!container) return;

        if (!buses || buses.length === 0) {
            container.innerHTML = `
                <div class="alert alert-warning mb-0" style="font-size:0.86rem;">
                    <i class="fa-solid fa-circle-info me-1"></i>
                    <strong>No suitable college bus found.</strong>
                    <div class="mt-1">${escapeHtmlSafe((meta && meta.message) || 'No college bus routes pass near both your selected starting location and destination.')}</div>
                </div>
            `;
            return;
        }

        container.innerHTML = `<div class="nearby-buses-grid">${buses.map(b => {
            const isLive = b.is_live === true;
            let statusBadge = '';
            if (isLive) {
                statusBadge = `<span class="badge badge-success"><i class="fa-solid fa-satellite-dish"></i> LIVE · ${escapeHtmlSafe(b.time_ago || 'just now')}</span>`;
            } else if (b.gps_status === 'OUTDATED') {
                statusBadge = `<span class="badge badge-danger"><i class="fa-solid fa-clock"></i> GPS Outdated (Not Live)</span>`;
            } else if (b.gps_status === 'NO_GPS') {
                statusBadge = `<span class="badge badge-warning">Waiting for Driver GPS</span>`;
            } else {
                statusBadge = `<span class="badge badge-secondary">Scheduled · Trip Idle</span>`;
            }

            const distDisplay = b.distance_km != null ? `${Number(b.distance_km).toFixed(2)} km` : '--';
            const distCaption = isLive ? 'Bus to You' : 'Nearest Stop';
            const etaDisplay = b.eta_text || '--';
            const stopsHint = [
                b.nearest_start_stop ? `Board near: ${b.nearest_start_stop}` : null,
                b.nearest_dest_stop ? `Drop near: ${b.nearest_dest_stop}` : null
            ].filter(Boolean).join(' · ');

            return `
                <div class="nearby-bus-card ${isLive ? 'is-live' : ''} ${Number(state.selectedTrackedBusId) === Number(b.bus_id) ? 'is-selected' : ''}" data-bus-id="${b.bus_id}">
                    <div class="nearby-bus-head">
                        <div>
                            <div style="font-weight:800; color:#0f172a; font-size:0.95rem;">
                                <i class="fa-solid fa-bus text-primary me-1"></i>${escapeHtmlSafe(b.bus_number)}
                            </div>
                            <div class="small text-muted">${escapeHtmlSafe(b.bus_name || 'College Express')}</div>
                        </div>
                        ${statusBadge}
                    </div>
                    <div style="font-size:0.82rem; font-weight:600; color:#1e40af;">
                        <i class="fa-solid fa-route me-1"></i>${escapeHtmlSafe(b.route_name || 'College Route')}
                    </div>
                    ${stopsHint ? `<div class="small text-muted" style="font-size:0.75rem;">${escapeHtmlSafe(stopsHint)}</div>` : ''}
                    <div class="nearby-bus-metrics">
                        <div><span class="text-muted">${distCaption}</span><strong>${escapeHtmlSafe(distDisplay)}</strong></div>
                        <div><span class="text-muted">ETA</span><strong>${escapeHtmlSafe(etaDisplay)}</strong></div>
                        <div><span class="text-muted">Speed</span><strong>${isLive && b.speed_kmh != null ? Number(b.speed_kmh).toFixed(1) + ' km/h' : '--'}</strong></div>
                    </div>
                    <button type="button" class="btn btn-sm ${isLive ? 'btn-success' : 'btn-outline-primary'}"
                            onclick="window.StudentMapEngine.trackNearbyBusLive(${Number(b.bus_id)})">
                        <i class="fa-solid fa-location-arrow"></i> ${isLive ? 'Track Live Bus' : 'View Bus & Route'}
                    </button>
                </div>
            `;
        }).join('')}</div>`;
    }

    function trackNearbyBusLive(busId) {
        if (!busId) return;
        state.selectedTrackedBusId = Number(busId);
        const existingFleetMk = state.fleetMarkers.get(Number(busId));
        if (existingFleetMk) {
            if (state.mode === 'google') existingFleetMk.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(existingFleetMk);
            state.fleetMarkers.delete(Number(busId));
        }
        document.querySelectorAll('.nearby-bus-card').forEach(card => {
            card.classList.toggle('is-selected', Number(card.getAttribute('data-bus-id')) === Number(busId));
        });
        if (typeof window.onBusChange === 'function') {
            window.onBusChange(busId);
        }
        if (typeof window.showToast === 'function') {
            window.showToast('Tracking selected bus live');
        }
    }

    function updateFleetMarkerOnMap(busInfo) {
        if (!state.mapInstance || !busInfo) return;
        const busId = Number(busInfo.id != null ? busInfo.id : busInfo.bus_id);
        if (!Number.isFinite(busId)) return;

        // Skip duplicate marker if actively tracked by single red busMarker or already shown in nearbyBusMarkers
        const isTrackedRed = Boolean(state.busMarker && state.lastBusGps && Number(state.lastBusGps.busId) === busId);
        const isShownInNearby = Array.isArray(state.lastNearbyBuses)
            && state.lastNearbyBuses.some(nb => Number(nb.bus_id) === busId && nb.is_live);
        const lat = busInfo.latitude != null ? parseFloat(busInfo.latitude) : NaN;
        const lon = busInfo.longitude != null ? parseFloat(busInfo.longitude) : NaN;
        const isLive = Boolean(busInfo.hasLiveGps !== false && busInfo.gpsStale !== true
            && busInfo.is_stale !== true && busInfo.trip_ended !== true
            && Number.isFinite(lat) && Number.isFinite(lon)
            && !(Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001));

        if (!isLive || isTrackedRed || isShownInNearby) {
            const old = state.fleetMarkers.get(busId);
            if (old) {
                if (state.mode === 'google') old.setMap(null);
                else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(old);
                state.fleetMarkers.delete(busId);
            }
            return;
        }

        const busNum = busInfo.busNumber || busInfo.bus_number || `Bus #${busId}`;
        const rName = busInfo.activeRouteName || busInfo.route_name || 'Live College Route';
        const spd = busInfo.speed != null ? Number(busInfo.speed).toFixed(1) : '0.0';
        const tAgo = busInfo.timeAgo || busInfo.time_ago || 'just now';
        const acc = busInfo.accuracy != null && !isNaN(Number(busInfo.accuracy)) ? `±${Math.round(Number(busInfo.accuracy))}m` : '';
        const existing = state.fleetMarkers.get(busId);
        const makeFleetHtml = (geo) => `
            <div style="font-family:inherit; min-width:190px; max-width:255px;">
                <strong>${escapeHtmlSafe(busNum)}</strong><br>
                <span style="font-size:0.78rem; color:#1e40af;">${escapeHtmlSafe(rName)}</span>
                ${buildLocationSnippetHtml(lat, lon, geo)}
                <div style="margin-top:3px; font-size:0.78rem;">
                    Speed: ${spd} km/h ${acc ? '· ' + acc : ''}<br>
                    <small class="text-success">Live GPS (${escapeHtmlSafe(tAgo)})</small>
                </div>
                <div style="margin-top:6px; display:flex; gap:6px; align-items:center; flex-wrap:wrap;">
                    <button type="button" onclick="window.StudentMapEngine.trackNearbyBusLive(${busId})" class="btn btn-sm btn-primary" style="padding:2px 8px;font-size:11px;">Track Bus</button>
                    <a href="https://www.google.com/maps/search/?api=1&query=${lat},${lon}" target="_blank" style="font-size:0.74rem; font-weight:600; color:#1d4ed8;">Google Maps</a>
                </div>
            </div>`;

        if (state.mode === 'google') {
            const pos = { lat, lng: lon };
            const title = `${busNum} · ${spd} km/h (${tAgo})`;
            if (!existing) {
                const mk = new window.google.maps.Marker({
                    position: pos,
                    map: state.mapInstance,
                    title,
                    icon: {
                        url: 'https://maps.google.com/mapfiles/ms/icons/bus.png',
                        scaledSize: new window.google.maps.Size(34, 34)
                    },
                    zIndex: 960
                });
                state.fleetMarkers.set(busId, mk);
                bindBusLocationPopup(mk, lat, lon, makeFleetHtml);
            } else {
                existing.setPosition(pos);
                existing.setTitle(title);
                bindBusLocationPopup(existing, lat, lon, makeFleetHtml);
            }
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const ll = [lat, lon];
            if (!existing) {
                const icon = L.divIcon({
                    className: 'custom-bus-div-icon',
                    html: '<div class="train-map-marker-pin" style="background:#0284c7;"><i class="fa-solid fa-bus"></i></div>',
                    iconSize: [36, 36],
                    iconAnchor: [18, 36],
                    popupAnchor: [0, -34]
                });
                const mk = L.marker(ll, { icon, zIndexOffset: 960 }).addTo(state.mapInstance);
                state.fleetMarkers.set(busId, mk);
                bindBusLocationPopup(mk, lat, lon, makeFleetHtml);
            } else {
                existing.setLatLng(ll);
                bindBusLocationPopup(existing, lat, lon, makeFleetHtml);
            }
        }
    }

    function refreshLiveNearbyCardsFromFleetMap(busMap) {
        if (!Array.isArray(state.lastNearbyBuses) || state.lastNearbyBuses.length === 0) return;
        let changed = false;
        state.lastNearbyBuses.forEach((b) => {
            const live = busMap.get(Number(b.bus_id));
            if (!live) return;
            if (live.activeTripId == null && live.trip_ended) {
                b.is_live = false;
                b.gps_status = 'IDLE';
                b.bus_latitude = null;
                b.bus_longitude = null;
                changed = true;
                return;
            }
            if (live.hasLiveGps === true && live.gpsStale === false && live.latitude != null && live.longitude != null) {
                const bLat = parseFloat(live.latitude);
                const bLon = parseFloat(live.longitude);
                if (!Number.isFinite(bLat) || !Number.isFinite(bLon)) return;
                b.is_live = true;
                b.gps_status = 'LIVE';
                b.bus_latitude = bLat;
                b.bus_longitude = bLon;
                b.speed_kmh = live.speed != null ? Number(live.speed) : 0;
                b.time_ago = live.timeAgo || 'just now';
                if (state.startLocation && Number.isFinite(state.startLocation.latitude)) {
                    const estKm = Number((haversineKm(bLat, bLon, state.startLocation.latitude, state.startLocation.longitude) * 1.18).toFixed(2));
                    b.bus_to_start_km = estKm;
                    b.distance_km = estKm;
                    const mins = estKm <= 0.15 ? 0 : Math.max(1, Math.round((estKm / 30.0) * 60.0));
                    b.eta_minutes = mins;
                    b.eta_text = estKm <= 0.15 ? 'At your location' : (mins < 60 ? `${mins} min${mins === 1 ? '' : 's'}` : `${Math.floor(mins / 60)} hr ${mins % 60} mins`);
                }
                changed = true;
            }
        });
        if (changed) {
            renderNearbyBusMarkers(state.lastNearbyBuses);
            renderNearbyBusCards(state.lastNearbyBuses, {});
        }
    }

    function updateLiveFleetMarkers(buses) {
        if (!Array.isArray(buses)) return;
        const activeIds = new Set();
        const busMap = new Map();
        buses.forEach((b) => {
            if (!b || b.id == null) return;
            if (b.category && String(b.category).toLowerCase() !== 'college') return;
            const id = Number(b.id);
            activeIds.add(id);
            busMap.set(id, b);
            updateFleetMarkerOnMap(b);
        });
        Array.from(state.fleetMarkers.keys()).forEach((id) => {
            if (!activeIds.has(id)) {
                const old = state.fleetMarkers.get(id);
                if (old) {
                    if (state.mode === 'google') old.setMap(null);
                    else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(old);
                }
                state.fleetMarkers.delete(id);
            }
        });
        refreshLiveNearbyCardsFromFleetMap(busMap);
    }

    function updateLiveFleetFromEvent(evt) {
        if (!evt) return;
        const busId = Number(evt.bus_id != null ? evt.bus_id : evt.busId);
        if (!Number.isFinite(busId)) return;
        const normalized = {
            id: busId,
            activeTripId: evt.trip_ended ? null : (evt.trip_id || evt.tripId || 1),
            trip_ended: Boolean(evt.trip_ended),
            busNumber: evt.bus_number || evt.busNumber,
            activeRouteName: evt.route_name || evt.routeName,
            latitude: evt.latitude,
            longitude: evt.longitude,
            speed: evt.speed,
            accuracy: evt.accuracy,
            timeAgo: evt.time_ago || 'just now',
            hasLiveGps: !evt.trip_ended && evt.latitude != null && evt.longitude != null,
            gpsStale: Boolean(evt.is_stale) || Boolean(evt.trip_ended)
        };
        updateFleetMarkerOnMap(normalized);
        const m = new Map();
        m.set(busId, normalized);
        refreshLiveNearbyCardsFromFleetMap(m);
    }

    // ------------------------------------------------------------------
    // 6. Live Bus Marker Updates (Synced from student_map.js Polling/SSE)
    // ------------------------------------------------------------------
    function cancelInteractiveBusAnimation() {
        if (state.busMarkerRafId != null && typeof cancelAnimationFrame === 'function') {
            cancelAnimationFrame(state.busMarkerRafId);
        }
        state.busMarkerRafId = null;
    }

    function setInteractiveFollowBus(follow) {
        state.isFollowingBus = Boolean(follow);
        const btn = document.getElementById('btnFollowBusInteractive');
        if (btn) {
            btn.style.display = (!state.isFollowingBus && state.lastBusGps) ? 'inline-flex' : 'none';
        }
    }

    function updateSignalStatus(kind, messageText) {
        const dot = document.getElementById('studentGpsDot');
        const txt = document.getElementById('studentGpsStatusText');
        if (dot) {
            dot.style.background = kind === 'live' ? '#16a34a' : (kind === 'weak' ? '#f59e0b' : '#dc2626');
        }
        if (txt && messageText) {
            txt.innerText = messageText;
        }
    }

    function updateInteractiveBusHeadingDom(headingVal, speedKmh) {
        const el = document.getElementById('interactiveBusHeadingIndicator');
        if (!el) return;
        const spd = Number(speedKmh);
        const hdg = Number(headingVal);
        if (Number.isFinite(spd) && spd >= 2.0 && Number.isFinite(hdg)) {
            const norm = ((hdg % 360) + 360) % 360;
            el.style.display = 'block';
            el.style.transform = `rotate(${norm.toFixed(1)}deg)`;
        } else {
            el.style.display = 'none';
        }
    }

    function setLiveBusLocation(busTelemetry) {
        if (!busTelemetry || busTelemetry.latitude == null || busTelemetry.longitude == null) {
            clearLiveBusMarker();
            updateSignalStatus('offline', 'Offline / trip ended — Waiting for live bus GPS');
            return;
        }
        if (busTelemetry.isStale === true) {
            clearLiveBusMarker();
            updateSignalStatus('offline', `Offline / trip ended — Last GPS ${busTelemetry.timeAgo || ''}`);
            return;
        }
        const lat = parseFloat(busTelemetry.latitude);
        const lon = parseFloat(busTelemetry.longitude);
        if (!Number.isFinite(lat) || !Number.isFinite(lon) || (Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001)) {
            clearLiveBusMarker();
            updateSignalStatus('offline', 'Offline / trip ended — Waiting for valid GPS');
            return;
        }

        const tripKey = `${busTelemetry.busId || 'none'}:${busTelemetry.tripId || 'none'}`;
        const incomingUpdatedAtMs = busTelemetry.updatedAtMs != null ? Number(busTelemetry.updatedAtMs) : 0;
        if (state.lastAppliedBusTripKey !== tripKey) {
            state.lastAppliedBusTripKey = tripKey;
            state.lastAppliedUpdatedAtMs = 0;
            state.busAnimatedPos = null;
            cancelInteractiveBusAnimation();
        } else if (incomingUpdatedAtMs > 0 && state.lastAppliedUpdatedAtMs > 0 && incomingUpdatedAtMs <= state.lastAppliedUpdatedAtMs) {
            return;
        }
        if (incomingUpdatedAtMs > 0) {
            state.lastAppliedUpdatedAtMs = incomingUpdatedAtMs;
        }

        const prev = state.lastBusGps;
        const acc = busTelemetry.accuracy != null ? Math.round(Number(busTelemetry.accuracy)) : null;
        const spd = busTelemetry.speed != null ? Number(busTelemetry.speed) : 0;
        const hdg = (busTelemetry.heading != null && Number.isFinite(Number(busTelemetry.heading))) ? Number(busTelemetry.heading) : null;
        const ageSec = busTelemetry.ageSec != null ? Number(busTelemetry.ageSec) : 0;
        const isSignalWeak = Boolean(busTelemetry.isSignalWeak) || ageSec >= 15 || (acc != null && acc > 150);

        state.lastBusGps = {
            busId: busTelemetry.busId,
            tripId: busTelemetry.tripId,
            busNumber: busTelemetry.busNumber || 'College Bus',
            latitude: lat,
            longitude: lon,
            accuracy: acc,
            speed: spd,
            heading: hdg,
            isSignalWeak: isSignalWeak,
            status: busTelemetry.routeDeviationStatus || 'ON_ROUTE',
            version: busTelemetry.routeVersion || 1,
            timeAgo: busTelemetry.timeAgo || 'just now'
        };

        if (isSignalWeak) {
            updateSignalStatus('weak', `Signal weak — ${state.lastBusGps.busNumber} (${state.lastBusGps.timeAgo})`);
        } else {
            updateSignalStatus('live', `Live — ${state.lastBusGps.busNumber} (${spd.toFixed(1)} km/h)`);
        }

        renderBusMarker();

        if (!prev && state.mapInstance && !state.selectedDestination && !state.startLocation && state.isFollowingBus) {
            centerOnBus();
        }

        if (state.selectedDestination && state.lastBusGps) {
            const movedKm = state.lastRoutedBusPos
                ? haversineKm(state.lastRoutedBusPos.lat, state.lastRoutedBusPos.lon, lat, lon)
                : 999;
            const statusChanged = prev && (prev.status !== state.lastBusGps.status || prev.version !== state.lastBusGps.version);
            if (statusChanged || movedKm >= RECALC_MIN_DISTANCE_KM) {
                maybeRecalculateDynamicRoute(Boolean(statusChanged));
            }
        }
    }

    function clearLiveBusMarker() {
        cancelInteractiveBusAnimation();
        state.lastBusGps = null;
        state.busAnimatedPos = null;
        state.lastAppliedBusTripKey = null;
        state.lastAppliedUpdatedAtMs = 0;
        if (state.busMarker) {
            if (state.mode === 'google') state.busMarker.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.busMarker);
            state.busMarker = null;
        }
        if (state.busAccuracyCircle) {
            if (state.mode === 'google') state.busAccuracyCircle.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.busAccuracyCircle);
            state.busAccuracyCircle = null;
        }
        setInteractiveFollowBus(true);
    }

    function animateInteractiveBusMarker(toLat, toLon, speedKmh, headingVal) {
        if (!state.mapInstance || !state.busMarker) return;
        let startLat = toLat;
        let startLon = toLon;
        if (state.busAnimatedPos && Number.isFinite(state.busAnimatedPos.lat) && Number.isFinite(state.busAnimatedPos.lon)) {
            startLat = state.busAnimatedPos.lat;
            startLon = state.busAnimatedPos.lon;
        } else if (state.mode === 'google' && typeof state.busMarker.getPosition === 'function') {
            const p = state.busMarker.getPosition();
            if (p) { startLat = p.lat(); startLon = p.lng(); }
        } else if (state.mode === 'leaflet' && typeof state.busMarker.getLatLng === 'function') {
            const p = state.busMarker.getLatLng();
            if (p) { startLat = p.lat; startLon = p.lng; }
        }

        cancelInteractiveBusAnimation();

        const applyFrame = (curLat, curLon) => {
            state.busAnimatedPos = { lat: curLat, lon: curLon };
            if (state.mode === 'google') {
                const pos = { lat: curLat, lng: curLon };
                if (state.busMarker) state.busMarker.setPosition(pos);
                if (state.busAccuracyCircle) state.busAccuracyCircle.setCenter(pos);
                if (state.isFollowingBus && !state.selectedDestination && state.mapInstance) {
                    state.mapInstance.panTo(pos);
                }
            } else if (state.mode === 'leaflet') {
                const ll = [curLat, curLon];
                if (state.busMarker) state.busMarker.setLatLng(ll);
                if (state.busAccuracyCircle) state.busAccuracyCircle.setLatLng(ll);
                if (state.isFollowingBus && !state.selectedDestination && state.mapInstance) {
                    state.mapInstance.panTo(ll, { animate: false });
                }
            }
        };

        const movedEnough = Math.abs(toLat - startLat) > 1e-6 || Math.abs(toLon - startLon) > 1e-6;
        if (!movedEnough || typeof requestAnimationFrame !== 'function') {
            applyFrame(toLat, toLon);
            return;
        }

        const durationMs = 1900;
        const startTs = performance.now();
        function step(nowTs) {
            const t = Math.min(1, Math.max(0, (nowTs - startTs) / durationMs));
            const eased = 1 - Math.pow(1 - t, 3);
            applyFrame(startLat + (toLat - startLat) * eased, startLon + (toLon - startLon) * eased);
            if (t < 1) {
                state.busMarkerRafId = requestAnimationFrame(step);
            } else {
                state.busMarkerRafId = null;
                state.busAnimatedPos = { lat: toLat, lon: toLon };
            }
        }
        state.busMarkerRafId = requestAnimationFrame(step);
    }

    function renderBusMarker() {
        if (!state.mapInstance || !state.lastBusGps) return;
        const b = state.lastBusGps;
        const title = `${b.busNumber} · Live Bus GPS (${b.speed.toFixed(1)} km/h · ${b.timeAgo})`;
        const accLabel = b.accuracy != null ? ` · ±${b.accuracy}m` : '';
        const radiusMeters = Math.max(5, b.accuracy != null ? b.accuracy : 15);
        const circleColor = b.isSignalWeak ? '#f59e0b' : '#2563eb';
        const isMoving = Number(b.speed) >= 2.0 && b.heading != null && Number.isFinite(Number(b.heading));
        const normalizedHeading = isMoving ? (((Number(b.heading) % 360) + 360) % 360) : 0;

        const makeTrackedBusHtml = (geo) => `
            <div style="font-family:inherit; min-width:200px; max-width:265px;">
                <strong>${escapeHtmlSafe(b.busNumber)}</strong><br>
                <span style="font-size:0.78rem; color:#475569;">Trip #${b.tripId || '--'} · ${escapeHtmlSafe(b.status)}</span>
                ${buildLocationSnippetHtml(b.latitude, b.longitude, geo)}
                <div style="margin-top:3px; font-size:0.78rem;">
                    Speed: ${b.speed.toFixed(1)} km/h${accLabel} · Updated ${escapeHtmlSafe(b.timeAgo)}
                </div>
                <div style="margin-top:5px;">
                    <a href="https://www.google.com/maps/search/?api=1&query=${b.latitude},${b.longitude}" target="_blank" style="font-size:0.75rem; font-weight:600; color:#1d4ed8;">Open in Google Maps</a>
                </div>
            </div>`;

        if (state.mode === 'google') {
            const pos = state.busAnimatedPos
                ? { lat: state.busAnimatedPos.lat, lng: state.busAnimatedPos.lon }
                : { lat: b.latitude, lng: b.longitude };
            const googleIcon = isMoving
                ? {
                    path: window.google.maps.SymbolPath.FORWARD_CLOSED_ARROW,
                    scale: 6.5,
                    rotation: normalizedHeading,
                    fillColor: '#1d4ed8',
                    fillOpacity: 1,
                    strokeColor: '#ffffff',
                    strokeWeight: 2
                }
                : {
                    path: window.google.maps.SymbolPath.CIRCLE,
                    scale: 11,
                    fillColor: '#1d4ed8',
                    fillOpacity: 1,
                    strokeColor: '#ffffff',
                    strokeWeight: 3
                };
            if (!state.busMarker) {
                state.busMarker = new window.google.maps.Marker({
                    position: pos,
                    map: state.mapInstance,
                    title,
                    icon: googleIcon,
                    label: {
                        text: '● Bus Live Location',
                        color: '#0f172a',
                        fontSize: '11px',
                        fontWeight: '700'
                    },
                    zIndex: 1000
                });
            } else {
                state.busMarker.setTitle(title);
                const headingChanged = !isMoving || state.busMarker.__lastHeading == null || Math.abs(state.busMarker.__lastHeading - normalizedHeading) >= 3;
                if (state.busMarker.__wasMoving !== isMoving || headingChanged) {
                    state.busMarker.setIcon(googleIcon);
                    state.busMarker.__wasMoving = isMoving;
                    state.busMarker.__lastHeading = isMoving ? normalizedHeading : null;
                }
            }
            if (!state.busAccuracyCircle) {
                state.busAccuracyCircle = new window.google.maps.Circle({
                    map: state.mapInstance,
                    center: pos,
                    radius: radiusMeters,
                    strokeColor: circleColor,
                    strokeOpacity: 0.75,
                    strokeWeight: 1,
                    fillColor: circleColor,
                    fillOpacity: 0.14,
                    clickable: false
                });
            } else {
                state.busAccuracyCircle.setRadius(radiusMeters);
                state.busAccuracyCircle.setOptions({ strokeColor: circleColor, fillColor: circleColor });
            }
            bindBusLocationPopup(state.busMarker, b.latitude, b.longitude, makeTrackedBusHtml);
            animateInteractiveBusMarker(b.latitude, b.longitude, b.speed, b.heading);
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const startLl = state.busAnimatedPos
                ? [state.busAnimatedPos.lat, state.busAnimatedPos.lon]
                : [b.latitude, b.longitude];
            if (!state.busMarker) {
                const icon = L.divIcon({
                    className: 'custom-bus-div-icon',
                    html: `<div class="tx-live-bus-wrap" id="interactiveBusMarkerBubble">
                        <div class="tx-bus-live-label">
                            <span class="tx-bus-live-dot" id="interactiveBusLiveLabelDot"></span>
                            <span>Bus Live Location</span>
                        </div>
                        <div class="tx-bus-halo"></div>
                        <span id="interactiveBusHeadingIndicator" style="display:none; position:absolute; inset:-6px; pointer-events:none; transition: transform 0.25s linear;">
                            <span style="position:absolute; top:-7px; left:50%; transform:translateX(-50%); width:0; height:0; border-left:6px solid transparent; border-right:6px solid transparent; border-bottom:10px solid #0f2d6b;"></span>
                        </span>
                        <div class="tx-bus-circle">
                            <i class="fa-solid fa-bus"></i>
                        </div>
                    </div>`,
                    iconSize: [44, 44],
                    iconAnchor: [22, 22],
                    popupAnchor: [0, -24]
                });
                state.busMarker = L.marker(startLl, { icon, zIndexOffset: 1000 }).addTo(state.mapInstance);
            }
            const dotEl = document.getElementById('interactiveBusLiveLabelDot');
            if (dotEl) dotEl.classList.toggle('is-weak', Boolean(b.isSignalWeak));
            if (!state.busAccuracyCircle) {
                state.busAccuracyCircle = L.circle(startLl, {
                    radius: radiusMeters,
                    color: circleColor,
                    fillColor: circleColor,
                    fillOpacity: 0.14,
                    weight: 1
                }).addTo(state.mapInstance);
            } else {
                state.busAccuracyCircle.setRadius(radiusMeters);
                state.busAccuracyCircle.setStyle({ color: circleColor, fillColor: circleColor });
            }
            updateInteractiveBusHeadingDom(b.heading, b.speed);
            bindBusLocationPopup(state.busMarker, b.latitude, b.longitude, makeTrackedBusHtml);
            animateInteractiveBusMarker(b.latitude, b.longitude, b.speed, b.heading);
        }
    }

    function buildInteractiveStopDivIcon(stop, isNext) {
        const name = stop.stopName || stop.stop_name || 'Bus Stop';
        if (isNext) {
            return L.divIcon({
                className: 'custom-stop-div-icon',
                html: `<div class="tx-next-stop-wrap">
                    <div class="tx-next-stop-callout">
                        <div class="tx-next-stop-callout-name">${escapeHtmlSafe(name)}</div>
                        <div class="tx-next-stop-callout-sub">(Next Stop)</div>
                    </div>
                    <div class="tx-next-stop-pin"></div>
                </div>`,
                iconSize: [28, 36],
                iconAnchor: [14, 34],
                popupAnchor: [0, -34]
            });
        }
        return L.divIcon({
            className: 'custom-stop-div-icon',
            html: '<div class="tx-other-stop-pin"></div>',
            iconSize: [14, 14],
            iconAnchor: [7, 13],
            popupAnchor: [0, -14]
        });
    }

    function clearRouteOverlay() {
        if (state.busRouteOutlineLine) {
            if (state.mode === 'google') state.busRouteOutlineLine.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.busRouteOutlineLine);
            state.busRouteOutlineLine = null;
        }
        if (state.busRouteLine) {
            if (state.mode === 'google') state.busRouteLine.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.busRouteLine);
            state.busRouteLine = null;
        }
        if (state.nextStopOutlineLine) {
            if (state.mode === 'google') state.nextStopOutlineLine.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.nextStopOutlineLine);
            state.nextStopOutlineLine = null;
        }
        if (state.nextStopSegmentLine) {
            if (state.mode === 'google') state.nextStopSegmentLine.setMap(null);
            else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.nextStopSegmentLine);
            state.nextStopSegmentLine = null;
        }
        state.nextStopCoords = null;
        if (Array.isArray(state.routeStopMarkers)) {
            state.routeStopMarkers.forEach(m => {
                if (state.mode === 'google') m.setMap(null);
                else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(m);
            });
        }
        state.routeStopMarkers = [];
        state.routeStopsData = [];
        state.routePolyCoords = null;
        state.routeNextStopId = null;
    }

    function renderInteractiveRouteOverlay() {
        if (!state.mapInstance) return;
        const stops = state.routeStopsData || [];
        let polyCoords = state.routePolyCoords;
        if ((!Array.isArray(polyCoords) || polyCoords.length < 2) && stops.length >= 2) {
            polyCoords = stops
                .map(s => [parseFloat(s.latitude), parseFloat(s.longitude)])
                .filter(pt => Number.isFinite(pt[0]) && Number.isFinite(pt[1]));
        }

        if (state.busRouteOutlineLine) {
            if (state.mode === 'google') state.busRouteOutlineLine.setMap(null);
            else if (state.mode === 'leaflet') state.mapInstance.removeLayer(state.busRouteOutlineLine);
            state.busRouteOutlineLine = null;
        }
        if (state.busRouteLine) {
            if (state.mode === 'google') state.busRouteLine.setMap(null);
            else if (state.mode === 'leaflet') state.mapInstance.removeLayer(state.busRouteLine);
            state.busRouteLine = null;
        }

        const isSatellite = state.mapType === 'satellite';
        if (Array.isArray(polyCoords) && polyCoords.length >= 2) {
            if (state.mode === 'google') {
                const gPath = polyCoords.map(pt => ({ lat: Number(pt[0]), lng: Number(pt[1]) }));
                if (isSatellite) {
                    state.busRouteOutlineLine = new window.google.maps.Polyline({
                        path: gPath,
                        geodesic: true,
                        strokeColor: '#ffffff',
                        strokeOpacity: 0.95,
                        strokeWeight: 8,
                        zIndex: 1
                    });
                    state.busRouteOutlineLine.setMap(state.mapInstance);
                }
                state.busRouteLine = new window.google.maps.Polyline({
                    path: gPath,
                    geodesic: true,
                    strokeColor: '#2563eb',
                    strokeOpacity: 0.94,
                    strokeWeight: 5,
                    zIndex: 2
                });
                state.busRouteLine.setMap(state.mapInstance);
            } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
                const lPath = polyCoords.map(pt => [Number(pt[0]), Number(pt[1])]);
                if (isSatellite) {
                    state.busRouteOutlineLine = L.polyline(lPath, {
                        color: '#ffffff',
                        weight: 8.5,
                        opacity: 0.95,
                        lineCap: 'round',
                        lineJoin: 'round'
                    }).addTo(state.mapInstance);
                }
                state.busRouteLine = L.polyline(lPath, {
                    color: '#2563eb',
                    weight: 5,
                    opacity: 0.94,
                    lineCap: 'round',
                    lineJoin: 'round'
                }).addTo(state.mapInstance);
            }
        }

        if (Array.isArray(state.routeStopMarkers)) {
            state.routeStopMarkers.forEach(m => {
                if (state.mode === 'google') m.setMap(null);
                else if (state.mode === 'leaflet') state.mapInstance.removeLayer(m);
            });
            state.routeStopMarkers = [];
        }

        stops.forEach((stop, idx) => {
            const lat = parseFloat(stop.latitude);
            const lon = parseFloat(stop.longitude);
            if (!Number.isFinite(lat) || !Number.isFinite(lon)) return;
            const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (idx + 1));
            const name = stop.stopName || stop.stop_name || 'Bus Stop';
            const isNext = state.routeNextStopId != null && Number(stop.id) === Number(state.routeNextStopId);

            if (state.mode === 'google') {
                const gm = new window.google.maps.Marker({
                    position: { lat, lng: lon },
                    map: state.mapInstance,
                    title: isNext ? `${name} (Next Stop)` : name,
                    label: isNext ? { text: `${name} (Next Stop)`, color: '#0f172a', fontSize: '11px', fontWeight: '700' } : undefined,
                    icon: {
                        path: window.google.maps.SymbolPath.CIRCLE,
                        scale: isNext ? 9 : 5,
                        fillColor: isNext ? '#f97316' : '#94a3b8',
                        fillOpacity: 1,
                        strokeColor: '#ffffff',
                        strokeWeight: 2
                    },
                    zIndex: isNext ? 800 : 100
                });
                gm.__stopData = stop;
                gm.addListener('click', () => {
                    if (typeof window.selectStopForEta === 'function') window.selectStopForEta(stop.id);
                });
                state.routeStopMarkers.push(gm);
            } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
                const lm = L.marker([lat, lon], {
                    icon: buildInteractiveStopDivIcon(stop, isNext),
                    zIndexOffset: isNext ? 800 : 100
                }).addTo(state.mapInstance);
                lm.__stopData = stop;
                lm.bindTooltip(`#${order} ${name}`, { permanent: false, direction: 'top', offset: [0, -14] });
                lm.on('click', () => {
                    if (typeof window.selectStopForEta === 'function') window.selectStopForEta(stop.id);
                });
                state.routeStopMarkers.push(lm);
            }
        });
    }

    function setRouteOverlay(stops, routeCoords = null, nextStopId = null) {
        if (Array.isArray(stops)) state.routeStopsData = stops;
        if (Array.isArray(routeCoords) && routeCoords.length >= 2) state.routePolyCoords = routeCoords;
        if (nextStopId !== undefined && nextStopId !== null) state.routeNextStopId = Number(nextStopId);
        renderInteractiveRouteOverlay();
    }

    function setNextStopId(nextStopId) {
        const norm = nextStopId != null ? Number(nextStopId) : null;
        if (state.routeNextStopId === norm) return;
        state.routeNextStopId = norm;
        if (state.mode === 'leaflet' && typeof L !== 'undefined' && state.routeStopMarkers.length > 0) {
            state.routeStopMarkers.forEach(m => {
                if (!m || !m.__stopData) return;
                const isNext = norm != null && Number(m.__stopData.id) === norm;
                m.setIcon(buildInteractiveStopDivIcon(m.__stopData, isNext));
                m.setZIndexOffset(isNext ? 800 : 100);
            });
        } else {
            renderInteractiveRouteOverlay();
        }
    }

    function setNextStopRoadSegment(coordsLatLon) {
        state.nextStopCoords = Array.isArray(coordsLatLon) && coordsLatLon.length >= 2 ? coordsLatLon : null;
        if (!state.mapInstance) return;
        if (state.nextStopOutlineLine) {
            if (state.mode === 'google') state.nextStopOutlineLine.setMap(null);
            else if (state.mode === 'leaflet') state.mapInstance.removeLayer(state.nextStopOutlineLine);
            state.nextStopOutlineLine = null;
        }
        if (state.nextStopSegmentLine) {
            if (state.mode === 'google') state.nextStopSegmentLine.setMap(null);
            else if (state.mode === 'leaflet') state.mapInstance.removeLayer(state.nextStopSegmentLine);
            state.nextStopSegmentLine = null;
        }
        if (!Array.isArray(coordsLatLon) || coordsLatLon.length < 2) return;

        const isSatellite = state.mapType === 'satellite';
        if (state.mode === 'google') {
            const gPath = coordsLatLon.map(pt => ({ lat: Number(pt[0]), lng: Number(pt[1]) }));
            if (isSatellite) {
                state.nextStopOutlineLine = new window.google.maps.Polyline({
                    path: gPath,
                    geodesic: true,
                    strokeColor: '#ffffff',
                    strokeOpacity: 0.9,
                    strokeWeight: 7.5,
                    zIndex: 3
                });
                state.nextStopOutlineLine.setMap(state.mapInstance);
            }
            state.nextStopSegmentLine = new window.google.maps.Polyline({
                path: gPath,
                geodesic: true,
                strokeOpacity: 0,
                zIndex: 4,
                icons: [{
                    icon: { path: 'M 0,-1 0,1', strokeOpacity: 0.95, strokeColor: '#f97316', scale: 4 },
                    offset: '0',
                    repeat: '14px'
                }]
            });
            state.nextStopSegmentLine.setMap(state.mapInstance);
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const lPath = coordsLatLon.map(pt => [Number(pt[0]), Number(pt[1])]);
            if (isSatellite) {
                state.nextStopOutlineLine = L.polyline(lPath, {
                    color: '#ffffff',
                    weight: 8,
                    opacity: 0.92,
                    lineCap: 'round',
                    lineJoin: 'round'
                }).addTo(state.mapInstance);
            }
            state.nextStopSegmentLine = L.polyline(lPath, {
                color: '#f97316',
                weight: 4.5,
                opacity: 0.95,
                dashArray: '8, 7',
                lineCap: 'round',
                lineJoin: 'round'
            }).addTo(state.mapInstance);
            if (state.nextStopSegmentLine.bringToFront) state.nextStopSegmentLine.bringToFront();
        }
    }

    function setMapType(typeName) {
        const norm = normalizeMapType(typeName);
        state.mapType = norm;
        const container = document.getElementById('studentInteractiveMap');
        applyMapTypeClassToEl(container, norm);

        if (!state.mapInstance) return;
        if (state.mode === 'google') {
            state.mapInstance.setMapTypeId(toGoogleMapTypeId(norm));
            state.mapInstance.setOptions({ styles: norm === 'default' ? PASTEL_GMAPS_STYLES : [] });
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            if (state.baseTileLayer && state.mapInstance.hasLayer(state.baseTileLayer)) {
                state.mapInstance.removeLayer(state.baseTileLayer);
            }
            if (norm === 'satellite' && state.mapInstance.getZoom() > 18) {
                state.mapInstance.setZoom(18);
            }
            state.baseTileLayer = createTransitLeafletTileLayer(norm).addTo(state.mapInstance);
            if (typeof state.baseTileLayer.bringToBack === 'function') {
                state.baseTileLayer.bringToBack();
            }
        }
        renderInteractiveRouteOverlay();
        if (state.nextStopCoords) {
            setNextStopRoadSegment(state.nextStopCoords);
        }
    }

    function zoomIn() {
        if (!state.mapInstance) return;
        if (state.mode === 'google') state.mapInstance.setZoom((state.mapInstance.getZoom() || 12) + 1);
        else if (typeof state.mapInstance.zoomIn === 'function') state.mapInstance.zoomIn();
    }

    function zoomOut() {
        if (!state.mapInstance) return;
        if (state.mode === 'google') state.mapInstance.setZoom(Math.max(2, (state.mapInstance.getZoom() || 12) - 1));
        else if (typeof state.mapInstance.zoomOut === 'function') state.mapInstance.zoomOut();
    }

    async function maybeRecalculateDynamicRoute(forceNow = false) {
        if (!state.selectedDestination) return;
        const busId = state.lastBusGps ? state.lastBusGps.busId : window.getCurrentSelectedBusId?.();
        if (!busId) return;

        const now = Date.now();
        if (!forceNow && state.routeRecalcInFlight) return;
        if (!forceNow && (now - state.lastRouteFetchMs) < RECALC_MIN_INTERVAL_MS) return;

        state.routeRecalcInFlight = true;
        state.lastRouteFetchMs = now;

        const d = state.selectedDestination;
        let url = `/api/student/routes/dynamic?bus_id=${encodeURIComponent(busId)}`
            + `&dest_lat=${encodeURIComponent(d.latitude)}&dest_lon=${encodeURIComponent(d.longitude)}`
            + `&dest_name=${encodeURIComponent(d.name)}`;
        const refStart = state.startLocation || state.studentGps;
        if (refStart) {
            url += `&student_lat=${encodeURIComponent(refStart.latitude)}&student_lon=${encodeURIComponent(refStart.longitude)}`;
        }

        try {
            const resp = await fetch(url, { cache: 'no-store' });
            const data = await resp.json();
            if (!data || !data.success || !data.location_available || !data.bus_location) return;

            state.lastRoutedBusPos = {
                lat: parseFloat(data.bus_location.latitude),
                lon: parseFloat(data.bus_location.longitude)
            };

            if (data.route_available && Array.isArray(data.route_geometry) && data.route_geometry.length >= 2) {
                renderDynamicRoutePolyline(data.route_geometry);
                const srcLabel = data.distance_source === 'google_routes_api' ? 'Google Routes API' : 'Live Bus Route';
                updateDynamicMetricsUI({
                    destName: d.name,
                    distText: `${Number(data.distance_km).toFixed(2)} km`,
                    etaText: data.eta_text || `${data.minutes} mins`,
                    remainingText: `Bus ➔ ${d.name} (${data.remaining_travel_time || data.eta_text})`,
                    sourceText: srcLabel
                });
            }
        } catch (err) {
            console.warn('[Student dynamic route calc notice]:', err);
        } finally {
            state.routeRecalcInFlight = false;
        }
    }

    function clearDynamicRoutePolyline() {
        if (!state.dynamicRouteLine) return;
        if (state.mode === 'google') state.dynamicRouteLine.setMap(null);
        else if (state.mode === 'leaflet' && state.mapInstance) state.mapInstance.removeLayer(state.dynamicRouteLine);
        state.dynamicRouteLine = null;
    }

    function renderDynamicRoutePolyline(coordsLatLon) {
        if (!state.mapInstance || !Array.isArray(coordsLatLon) || coordsLatLon.length < 2) return;
        clearDynamicRoutePolyline();

        if (state.mode === 'google') {
            const path = coordsLatLon.map(pt => ({ lat: Number(pt[0]), lng: Number(pt[1]) }));
            state.dynamicRouteLine = new window.google.maps.Polyline({
                path,
                geodesic: true,
                strokeColor: '#16a34a',
                strokeOpacity: 0.9,
                strokeWeight: 4
            });
            state.dynamicRouteLine.setMap(state.mapInstance);
        } else if (state.mode === 'leaflet' && typeof L !== 'undefined') {
            const latLngs = coordsLatLon.map(pt => [Number(pt[0]), Number(pt[1])]);
            state.dynamicRouteLine = L.polyline(latLngs, {
                color: '#16a34a',
                weight: 4,
                opacity: 0.88,
                dashArray: '8, 6'
            }).addTo(state.mapInstance);
        }
    }

    function centerOnBus() {
        setInteractiveFollowBus(true);
        const pos = state.busAnimatedPos || state.lastBusGps;
        if (!state.mapInstance || !pos) return;
        const targetLat = pos.lat != null ? pos.lat : pos.latitude;
        const targetLon = pos.lon != null ? pos.lon : pos.longitude;
        if (state.mode === 'google') {
            state.mapInstance.panTo({ lat: targetLat, lng: targetLon });
            if (state.mapInstance.getZoom() < 14) state.mapInstance.setZoom(14);
        } else {
            const z = Math.max(state.mapInstance.getZoom() || 12, 15);
            state.mapInstance.setView([targetLat, targetLon], z);
        }
    }

    function centerOnStartLocation() {
        const target = state.startLocation || state.studentGps;
        if (!state.mapInstance || !target) {
            useMyCurrentLocation();
            return;
        }
        if (state.mode === 'google') {
            state.mapInstance.panTo({ lat: target.latitude, lng: target.longitude });
            if (state.mapInstance.getZoom() < 15) state.mapInstance.setZoom(15);
        } else {
            state.mapInstance.setView([target.latitude, target.longitude], 15);
        }
    }

    function fitAllNavBounds(extraBuses = null) {
        if (!state.mapInstance) return;
        const pts = [];
        if (state.startLocation) pts.push([state.startLocation.latitude, state.startLocation.longitude]);
        else if (state.studentGps) pts.push([state.studentGps.latitude, state.studentGps.longitude]);
        if (state.selectedDestination) pts.push([state.selectedDestination.latitude, state.selectedDestination.longitude]);
        if (state.lastBusGps) pts.push([state.lastBusGps.latitude, state.lastBusGps.longitude]);
        if (Array.isArray(extraBuses)) {
            extraBuses.forEach(b => {
                if (b && b.is_live && b.bus_latitude != null && b.bus_longitude != null) {
                    pts.push([Number(b.bus_latitude), Number(b.bus_longitude)]);
                }
            });
        }
        if (pts.length === 0) return;

        if (state.mode === 'google') {
            const bounds = new window.google.maps.LatLngBounds();
            pts.forEach(p => bounds.extend({ lat: p[0], lng: p[1] }));
            state.mapInstance.fitBounds(bounds);
        } else if (typeof L !== 'undefined') {
            if (pts.length === 1) {
                state.mapInstance.setView(pts[0], 14);
            } else {
                const bounds = L.latLngBounds(pts);
                state.mapInstance.fitBounds(bounds.pad(0.18));
            }
        }
    }

    async function searchAndPickDestination(query) {
        const input = document.getElementById('yourDestinationInput');
        if (input) {
            input.value = query || '';
            input.focus();
        }
        state.selectedDestination = null;
        updateClearButtons();
        if (query && query.trim().length >= 2) {
            await fetchPlaceSuggestions('dest', query.trim());
        }
    }

    function boot() {
        initInteractiveMap();
        initAutocompleteField('start');
        initAutocompleteField('dest');
        updateClearButtons();
    }

    window.StudentMapEngine = {
        boot,
        initInteractiveMap,
        useMyCurrentLocation,
        requestStudentGpsLocation: useMyCurrentLocation,
        clearStartLocation,
        clearDestinationLocation,
        clearCustomDestination: clearDestinationLocation,
        swapStartAndDestination,
        findNearbyBuses,
        trackNearbyBusLive,
        searchAndPickDestination,
        setLiveBusLocation,
        clearLiveBusMarker,
        updateLiveFleetMarkers,
        updateLiveFleetFromEvent,
        selectCustomDestination: setDestinationLocation,
        maybeRecalculateDynamicRoute,
        centerOnBus,
        setInteractiveFollowBus,
        updateSignalStatus,
        setRouteOverlay,
        setNextStopId,
        setNextStopRoadSegment,
        clearRouteOverlay,
        setMapType,
        getMapType: () => state.mapType,
        zoomIn,
        zoomOut,
        centerOnStudent: centerOnStartLocation,
        fitAllNavBounds,
        getStartLocation: () => state.startLocation,
        getStudentGps: () => state.studentGps,
        getSelectedDestination: () => state.selectedDestination
    };

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', boot);
    } else {
        setTimeout(boot, 0);
    }
})();

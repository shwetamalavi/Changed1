/**
 * TRANSITX-Real-Time bus Tracking and ETA System
 * Student Dashboard - Leaflet Map & Live Tracking Script
 *
 * Responsibilities:
 * 1. Initialize Leaflet map with OpenStreetMap tiles.
 * 2. Fetch and render bus route path and sequential bus stop markers.
 * 3. Periodically poll for latest GPS bus telemetry (lat, lon, speed, heading).
 * 4. Smoothly update bus marker location on the map.
 * 5. Handle GPS failures, offline states, and stale data alerts gracefully.
 * 6. Calculate and display approximate ETA and distance to selected stops using Haversine formula.
 */

// Global State
let map = null;
let busMarker = null;
let busAccuracyCircle = null;
let stopMarkers = [];
let routePolyline = null;
let routeOutlinePolyline = null;
let altRoutePolyline = null;
let nextStopSegmentPolyline = null;
let nextStopOutlinePolyline = null;
let modalBaseTileLayer = null;
let currentTransitMapType = 'default';
let lastRoutePolyCoords = null;
let lastNextStopSegCoords = null;
let activeNextStopMarkerId = null;
let lastNextSegKey = null;
let nextSegFetchInFlight = false;
let lastOrigGeomKey = null;
let lastAltGeomKey = null;
let lastDynamicRouteCache = { routeVersion: null, deviationStatus: 'ON_ROUTE', originalGeom: null, activeGeom: null, rerouteReason: null, nextStopId: null, nextStopName: null };
let currentBusId = null;
let currentRouteId = null;
let currentRouteStops = [];
let selectedTargetStopId = null;
let userSelectedTargetStop = false;
let routeProgressState = {
    routeId: null,
    busId: null,
    direction: null,
    arrivedStopIds: new Set(),
    departedStopIds: new Set(),
    maxConfirmedPassedIdx: -1
};
let lastAutoEtaFetchMs = 0;
let lastAutoEtaStopId = null;
let pollingInterval = null;
let userManuallySelectedRoute = false;
let fleetSyncInterval = null;
let allBusesUnsubscribe = null;
let pendingSubscriptionBusId = null;
let lastKnownLocation = null;
let lastKnownLocationTimestampMs = 0;
let studentFreshnessInterval = null;
let busMarkerRafId = null;
let busMarkerCurrentLatLng = null;
let isFollowingBusModal = true;
let lastAppliedBusTripKey = null;
let lastAppliedUpdatedAtMs = 0;
let busHeadingDeg = 0;

function cancelModalBusAnimation() {
    if (busMarkerRafId != null && typeof cancelAnimationFrame === 'function') {
        cancelAnimationFrame(busMarkerRafId);
    }
    busMarkerRafId = null;
}

function setModalFollowBus(follow) {
    isFollowingBusModal = Boolean(follow);
    const btn = document.getElementById('btnFollowBusModal');
    if (btn) {
        btn.style.display = (!isFollowingBusModal && lastKnownLocation) ? 'inline-flex' : 'none';
    }
}
window.setModalFollowBus = setModalFollowBus;

function updateModalBusHeadingDom(headingVal, speedKmh) {
    const el = document.getElementById('busHeadingIndicator');
    if (!el) return;
    const spd = Number(speedKmh);
    const hdg = Number(headingVal);
    if (Number.isFinite(spd) && spd >= 2.0 && Number.isFinite(hdg)) {
        const normalized = ((hdg % 360) + 360) % 360;
        busHeadingDeg = normalized;
        el.style.display = 'block';
        el.style.transform = `rotate(${normalized.toFixed(1)}deg)`;
    } else {
        el.style.display = 'none';
    }
}

function animateModalBusMarker(targetLat, targetLon, speedKmh, headingVal, accuracyMeters) {
    if (!map || !busMarker) return;
    const toLat = Number(targetLat);
    const toLon = Number(targetLon);
    if (!Number.isFinite(toLat) || !Number.isFinite(toLon)) return;

    updateModalBusHeadingDom(headingVal, speedKmh);

    let startLat = toLat;
    let startLon = toLon;
    if (busMarkerCurrentLatLng && Number.isFinite(busMarkerCurrentLatLng[0]) && Number.isFinite(busMarkerCurrentLatLng[1])) {
        startLat = busMarkerCurrentLatLng[0];
        startLon = busMarkerCurrentLatLng[1];
    } else if (typeof busMarker.getLatLng === 'function') {
        const cur = busMarker.getLatLng();
        if (cur && Number.isFinite(cur.lat) && Number.isFinite(cur.lng)) {
            startLat = cur.lat;
            startLon = cur.lng;
        }
    }

    cancelModalBusAnimation();

    const movedEnough = Math.abs(toLat - startLat) > 1e-6 || Math.abs(toLon - startLon) > 1e-6;
    if (!movedEnough || typeof requestAnimationFrame !== 'function') {
        busMarkerCurrentLatLng = [toLat, toLon];
        busMarker.setLatLng(busMarkerCurrentLatLng);
        if (busAccuracyCircle) busAccuracyCircle.setLatLng(busMarkerCurrentLatLng);
        if (isFollowingBusModal && map) map.panTo(busMarkerCurrentLatLng, { animate: false });
        return;
    }

    const durationMs = 1900;
    const startTs = performance.now();

    function step(nowTs) {
        const elapsed = nowTs - startTs;
        const t = Math.min(1, Math.max(0, elapsed / durationMs));
        const eased = 1 - Math.pow(1 - t, 3);
        const curLat = startLat + (toLat - startLat) * eased;
        const curLon = startLon + (toLon - startLon) * eased;
        busMarkerCurrentLatLng = [curLat, curLon];
        if (busMarker) busMarker.setLatLng(busMarkerCurrentLatLng);
        if (busAccuracyCircle) busAccuracyCircle.setLatLng(busMarkerCurrentLatLng);
        if (isFollowingBusModal && map) {
            map.panTo(busMarkerCurrentLatLng, { animate: false });
        }
        if (t < 1) {
            busMarkerRafId = requestAnimationFrame(step);
        } else {
            busMarkerRafId = null;
            busMarkerCurrentLatLng = [toLat, toLon];
        }
    }

    busMarkerRafId = requestAnimationFrame(step);
}

// Destination-Based Route Selection State
let selectedDestination = '';
let selectedBoardingPoint = '';
let currentResolvedRoute = null;
let currentDirection = 'forward'; // 'forward' = Towards PESITM Campus, 'reverse' = Towards Destination
window.ALL_CATALOG_STOPS = [];
window.ROUTE_STOP_OPTIONS = {};
let comboboxSearchTimers = {};
let comboboxGeoResults = { from: [], to: [] };
let comboboxSuppressFilterOnce = { from: false, to: false };

// Directory of the 5 Registered College Routes
const ROUTE_DIRECTORY = {
    1: {
        id: 1,
        name: 'Route 1: Shivamogga KSRTC to PESITM Campus',
        shortName: 'Shivamogga KSRTC to PESITM Campus',
        source: 'Shivamogga KSRTC Bus Stand',
        destination: 'PESITM Campus',
        defaultBusId: 1
    },
    2: {
        id: 2,
        name: 'Route 2: Railway Station to PESITM Campus',
        shortName: 'Railway Station to PESITM Campus',
        source: 'Shivamogga Town Railway Station',
        destination: 'PESITM Campus',
        defaultBusId: 2
    },
    3: {
        id: 3,
        name: 'Route 3: Vidyanagar to PESITM Campus',
        shortName: 'Vidyanagar to PESITM Campus',
        source: 'Vidyanagar',
        destination: 'PESITM Campus',
        defaultBusId: 3
    },
    4: {
        id: 4,
        name: 'Route 4: Arenakoppa to PESITM Campus',
        shortName: 'Arenakoppa to PESITM Campus',
        source: 'Arenakoppa',
        destination: 'PESITM Campus',
        defaultBusId: 4
    },
    5: {
        id: 5,
        name: 'Route 5: Bhadravathi to PESITM Campus',
        shortName: 'Bhadravathi to PESITM Campus',
        source: 'Bhadravathi',
        destination: 'PESITM Campus',
        defaultBusId: 5
    },
    6: {
        id: 6,
        name: 'Route 6: Tiptur to PESITM Campus',
        shortName: 'Tiptur to PESITM Campus',
        source: 'Tiptur (Manchenahalli Cross)',
        destination: 'PESITM Campus',
        defaultBusId: 6
    },
    10: {
        id: 10,
        name: 'Route 10: Old town (Bhadravathi)',
        shortName: 'Old town (Bhadravathi) to PESITM Campus',
        source: 'Siddharudha nagar',
        destination: 'PESITM Campus, Sagar Road',
        defaultBusId: 10
    }
};

const EXTERNAL_DESTINATIONS = [
    { value: 'Shivamogga KSRTC Bus Stand', label: 'Shivamogga KSRTC Bus Stand', routeId: 1 },
    { value: 'Shivamogga Town Railway Station', label: 'Shivamogga Town Railway Station', routeId: 2 },
    { value: 'Vidyanagar', label: 'Vidyanagar', routeId: 3 },
    { value: 'Arenakoppa', label: 'Arenakoppa', routeId: 4 },
    { value: 'Bhadravathi', label: 'Bhadravathi', routeId: 5 },
    { value: 'Tiptur (Manchenahalli Cross - 13°13\'21.0"N 76°30\'33.3"E)', label: 'Tiptur (Manchenahalli Cross)', routeId: 6 },
    { value: 'Tiptur', label: 'Tiptur', routeId: 6 },
    { value: 'Siddharudha nagar', label: 'Siddharudha nagar (Old Town Bhadravathi)', routeId: 10 },
    { value: 'Hosmane last circle', label: 'Hosmane last circle', routeId: 10 }
];

const ALL_STATIONS = [
    { value: 'Shivamogga KSRTC Bus Stand', label: 'Shivamogga KSRTC Bus Stand' },
    { value: 'Shivamogga Town Railway Station', label: 'Shivamogga Town Railway Station' },
    { value: 'Vidyanagar', label: 'Vidyanagar' },
    { value: 'Arenakoppa', label: 'Arenakoppa' },
    { value: 'Bhadravathi', label: 'Bhadravathi' },
    { value: 'Siddharudha nagar', label: 'Siddharudha nagar (Old Town Bhadravathi)' },
    { value: 'Hosmane last circle', label: 'Hosmane last circle' },
    { value: 'Tiptur (Manchenahalli Cross - 13°13\'21.0"N 76°30\'33.3"E)', label: 'Tiptur (Manchenahalli Cross)' },
    { value: 'PESITM Campus', label: 'PESITM Campus' }
];

// Default Map Center: PESITM Campus, Sagar Road, Shivamogga (Shimoga)
const PESIT_DEFAULT_COORDS = [13.96150000, 75.50820000];
const DEFAULT_ZOOM = 13;

// Embedded Instant Fallback Route Stops (Ensures stops load with 0ms delay even offline or on cellular lag)
const FALLBACK_ROUTE_STOPS = {
    1: [
        { id: 19, stopName: 'Shivamogga KSRTC Central Stand', stopOrder: 1, latitude: 13.92899, longitude: 75.56806 },
        { id: 20, stopName: 'Gopi Circle (Nehru Road)', stopOrder: 2, latitude: 13.935, longitude: 75.5715 },
        { id: 21, stopName: 'Mahaveer Circle (Durgigudi)', stopOrder: 3, latitude: 13.9328, longitude: 75.563 },
        { id: 22, stopName: 'Alkola Circle (Sagar Road)', stopOrder: 4, latitude: 13.9474, longitude: 75.5433 },
        { id: 23, stopName: 'Navule Bypass / Ring Road Junction', stopOrder: 5, latitude: 13.9511, longitude: 75.535 },
        { id: 24, stopName: 'Kotegangoor Post', stopOrder: 6, latitude: 13.9575, longitude: 75.5195 },
        { id: 25, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 7, latitude: 13.9615, longitude: 75.5082 }
    ],
    2: [
        { id: 26, stopName: 'Shivamogga Town Railway Station', stopOrder: 1, latitude: 13.9438, longitude: 75.5836 },
        { id: 27, stopName: 'Vinobhanagar Main Road', stopOrder: 2, latitude: 13.9492, longitude: 75.5592 },
        { id: 28, stopName: 'APMC Market Yard (Sagar Road)', stopOrder: 3, latitude: 13.94091, longitude: 75.54996 },
        { id: 29, stopName: 'Alkola Circle', stopOrder: 4, latitude: 13.9474, longitude: 75.5433 },
        { id: 30, stopName: 'Navule Gate', stopOrder: 5, latitude: 13.9511, longitude: 75.535 },
        { id: 31, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 6, latitude: 13.9615, longitude: 75.5082 }
    ],
    3: [
        { id: 32, stopName: 'Vidyanagar B.H. Road', stopOrder: 1, latitude: 13.912, longitude: 75.578 },
        { id: 33, stopName: 'Shivamogga KSRTC Central Stand', stopOrder: 2, latitude: 13.92899, longitude: 75.56806 },
        { id: 34, stopName: 'Gopi Circle', stopOrder: 3, latitude: 13.935, longitude: 75.5715 },
        { id: 35, stopName: 'Alkola Circle', stopOrder: 4, latitude: 13.9474, longitude: 75.5433 },
        { id: 36, stopName: 'Kotegangoor Post', stopOrder: 5, latitude: 13.9575, longitude: 75.5195 },
        { id: 37, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 6, latitude: 13.9615, longitude: 75.5082 }
    ],
    4: [
        { id: 38, stopName: 'Arenakoppa', stopOrder: 1, latitude: 14.0473671, longitude: 75.4554596 },
        { id: 39, stopName: 'Ayanur Bus Stand (NH-206)', stopOrder: 2, latitude: 14.0152, longitude: 75.4523 },
        { id: 40, stopName: 'Haramaghatta Cross (Sagar Road)', stopOrder: 3, latitude: 13.9918, longitude: 75.4782 },
        { id: 41, stopName: 'Navule Bypass Junction', stopOrder: 4, latitude: 13.972, longitude: 75.498 },
        { id: 42, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 5, latitude: 13.9615, longitude: 75.5082 }
    ],
    5: [
        { id: 43, stopName: 'Bhadravathi (Hutha Colony / B.H. Road)', stopOrder: 1, latitude: 13.852685, longitude: 75.7148728 },
        { id: 44, stopName: 'Bhadravathi KSRTC Bus Stand', stopOrder: 2, latitude: 13.8435, longitude: 75.7032 },
        { id: 45, stopName: 'Nidige Industrial Area Cross', stopOrder: 3, latitude: 13.882, longitude: 75.642 },
        { id: 46, stopName: 'Vidyanagar Junction (B.H. Road)', stopOrder: 4, latitude: 13.912, longitude: 75.578 },
        { id: 47, stopName: 'Gopi Circle (Nehru Road)', stopOrder: 5, latitude: 13.935, longitude: 75.5715 },
        { id: 48, stopName: 'Alkola Circle (Sagar Road)', stopOrder: 6, latitude: 13.9474, longitude: 75.5433 },
        { id: 49, stopName: 'Navule Bypass Junction', stopOrder: 7, latitude: 13.9511, longitude: 75.535 },
        { id: 50, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 8, latitude: 13.9615, longitude: 75.5082 }
    ],
    6: [
        { id: 101, stopName: 'Tiptur (Manchenahalli Cross - 13°13\'21.0"N 76°30\'33.3"E)', stopOrder: 1, latitude: 13.2225083, longitude: 76.50924 },
        { id: 102, stopName: 'Tiptur KSRTC Bus Stand (B.H. Road)', stopOrder: 2, latitude: 13.2562, longitude: 76.4785 },
        { id: 103, stopName: 'Arsikere KSRTC Bus Stand', stopOrder: 3, latitude: 13.3130, longitude: 76.2570 },
        { id: 104, stopName: 'Banavara Junction (NH-69)', stopOrder: 4, latitude: 13.4150, longitude: 76.1680 },
        { id: 105, stopName: 'Kadur KSRTC Bus Stand', stopOrder: 5, latitude: 13.5530, longitude: 76.0120 },
        { id: 106, stopName: 'Birur Junction (B.H. Road)', stopOrder: 6, latitude: 13.6080, longitude: 75.9720 },
        { id: 107, stopName: 'Tarikere Town Bus Stand', stopOrder: 7, latitude: 13.7120, longitude: 75.8150 },
        { id: 108, stopName: 'Bhadravathi (Hutha Colony / B.H. Road)', stopOrder: 8, latitude: 13.852685, longitude: 75.7148728 },
        { id: 109, stopName: 'Bhadravathi KSRTC Bus Stand', stopOrder: 9, latitude: 13.8435, longitude: 75.7032 },
        { id: 110, stopName: 'Nidige Industrial Area Cross', stopOrder: 10, latitude: 13.8820, longitude: 75.6420 },
        { id: 111, stopName: 'Vidyanagar Junction (Shivamogga)', stopOrder: 11, latitude: 13.9120, longitude: 75.5780 },
        { id: 112, stopName: 'Gopi Circle (Nehru Road)', stopOrder: 12, latitude: 13.9350, longitude: 75.5715 },
        { id: 113, stopName: 'Alkola Circle (Sagar Road)', stopOrder: 13, latitude: 13.9474, longitude: 75.5433 },
        { id: 114, stopName: 'Navule Bypass / Ring Road Junction', stopOrder: 14, latitude: 13.9511, longitude: 75.5350 },
        { id: 115, stopName: 'Kotegangoor Post', stopOrder: 15, latitude: 13.9575, longitude: 75.5195 },
        { id: 116, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 16, latitude: 13.9615, longitude: 75.5082 }
    ],
    10: [
        { id: 1001, stopName: 'Siddharudha nagar', stopOrder: 1, latitude: 13.8442, longitude: 75.7095 },
        { id: 1002, stopName: 'Kanchibaglu', stopOrder: 2, latitude: 13.8460, longitude: 75.7082 },
        { id: 1003, stopName: 'Hosmane last circle', stopOrder: 3, latitude: 13.8555, longitude: 75.7010 },
        { id: 1004, stopName: 'Hosmane tamil school', stopOrder: 4, latitude: 13.8542, longitude: 75.7022 },
        { id: 1005, stopName: 'Hosmane bhovi colony(Temple)', stopOrder: 5, latitude: 13.8528, longitude: 75.7035 },
        { id: 1006, stopName: 'Rangappa Circle', stopOrder: 6, latitude: 13.8511, longitude: 75.7047 },
        { id: 1007, stopName: 'Madhavchari circle', stopOrder: 7, latitude: 13.8475, longitude: 75.7030 },
        { id: 1008, stopName: 'Market', stopOrder: 8, latitude: 13.8452, longitude: 75.7016 },
        { id: 1009, stopName: 'Halappa Circle', stopOrder: 9, latitude: 13.8431, longitude: 75.7003 },
        { id: 1010, stopName: 'KSRTC bus stand', stopOrder: 10, latitude: 13.843588, longitude: 75.703185 },
        { id: 1011, stopName: 'Hutta stop', stopOrder: 11, latitude: 13.845912, longitude: 75.6935 },
        { id: 1012, stopName: 'Vidhyadhiraja (ITI)', stopOrder: 12, latitude: 13.849463, longitude: 75.683777 },
        { id: 1013, stopName: 'kadada katte', stopOrder: 13, latitude: 13.854113, longitude: 75.681545 },
        { id: 1014, stopName: 'Bilki cross', stopOrder: 14, latitude: 13.858428, longitude: 75.6755 },
        { id: 1015, stopName: 'JD katte', stopOrder: 15, latitude: 13.867461, longitude: 75.671369 },
        { id: 1016, stopName: 'Old JD katte', stopOrder: 16, latitude: 13.872445, longitude: 75.663357 },
        { id: 1017, stopName: 'Dairy', stopOrder: 17, latitude: 13.881078, longitude: 75.656557 },
        { id: 1018, stopName: 'Machenhalli (KEONICS)', stopOrder: 18, latitude: 13.885724, longitude: 75.647741 },
        { id: 1019, stopName: 'Bidre (malnad hsptl)', stopOrder: 19, latitude: 13.887492, longitude: 75.644431 },
        { id: 1020, stopName: 'Nidge', stopOrder: 20, latitude: 13.887234, longitude: 75.630026 },
        { id: 1021, stopName: 'Jail road (sogane cross)', stopOrder: 21, latitude: 13.8925, longitude: 75.6255 },
        { id: 1022, stopName: 'Malavagoppa Bakery', stopOrder: 22, latitude: 13.898626, longitude: 75.622033 },
        { id: 1023, stopName: 'Malavagoppa temple', stopOrder: 23, latitude: 13.9022, longitude: 75.6165 },
        { id: 1024, stopName: 'Sugar Factory', stopOrder: 24, latitude: 13.9075, longitude: 75.6095 },
        { id: 1025, stopName: 'Harige', stopOrder: 25, latitude: 13.911178, longitude: 75.601753 },
        { id: 1026, stopName: 'PESITM Campus Main Gate (Sagar Road)', stopOrder: 26, latitude: 13.9615, longitude: 75.5082 }
    ]
};

// Immediate Boot Handler: Runs whether DOMContentLoaded has already fired or not
function bootStudentDashboard() {
    console.log('[TRANSITX] Booting Student Dashboard...');
    try {
        initMapTypeSelectorUi();
    } catch (e) {
        console.warn('initMapTypeSelectorUi notice:', e);
    }
    try {
        initLeafletMap();
    } catch (e) {
        console.warn('initLeafletMap notice:', e);
    }
    try {
        restoreSavedAlarm();
    } catch (e) {
        console.warn('restoreSavedAlarm notice:', e);
    }
    try {
        initDestinationRouteSelector();
    } catch (e) {
        console.warn('initDestinationRouteSelector notice:', e);
    }
}

/**
 * Populate stations on either <select> or editable <input> combobox
 */
function ensureDropdownStations(selectEl, defaultVal, placeholder) {
    if (!selectEl) return;
    if (selectEl.tagName === 'SELECT') {
        if (selectEl.options.length <= 1) {
            selectEl.innerHTML = `<option value="" disabled>${placeholder}</option>`;
            ALL_STATIONS.forEach(st => {
                const opt = document.createElement('option');
                opt.value = st.value;
                opt.textContent = st.label;
                selectEl.appendChild(opt);
            });
        }
    } else if (placeholder) {
        selectEl.placeholder = placeholder;
    }
    if (defaultVal && !selectEl.value) {
        selectEl.value = defaultVal;
    }
}

/**
 * Handle Direct Route Selection by Student (Requirement 4)
 * Allows students to choose an available route created by Admin
 */
async function onStudentRouteSelect(routeId, isUserAction = true) {
    console.log('[TRANSITX] onStudentRouteSelect:', routeId);
    if (!routeId) return;
    if (isUserAction) userManuallySelectedRoute = true;
    const rId = parseInt(routeId);
    currentRouteId = rId;
    userSelectedTargetStop = false;
    routeProgressState = {
        routeId: rId, busId: null, direction: 'forward',
        arrivedStopIds: new Set(), departedStopIds: new Set(), maxConfirmedPassedIdx: -1
    };

    // 1. Locate Route Data from window.ALL_ROUTES or fetch from backend
    let routeData = null;
    if (window.ALL_ROUTES && window.ALL_ROUTES.length > 0) {
        routeData = window.ALL_ROUTES.find(r => r.id === rId);
    }

    // Fallback if not found in memory
    if (!routeData) {
        try {
            const resp = await fetch(`/api/routes/${rId}`);
            const data = await resp.json();
            if (data.success && data.route) {
                routeData = data.route;
            }
        } catch (e) {
            console.warn('[Error fetching route metadata]:', e);
        }
    }

    const routeName = routeData ? (routeData.routeName || routeData.name) : `Route ${rId}`;
    const startPoint = routeData ? (routeData.startingPoint || routeData.source || 'Starting Point') : 'Starting Point';
    const destination = routeData ? (routeData.destination || 'PESITM Campus') : 'PESITM Campus';

    // Prefer a fresh active trip bus on this route if one is running (check live ALL_BUSES + busSelect)
    const busSelect = document.getElementById('busSelect');
    const routeActiveBuses = (Array.isArray(window.ALL_BUSES) ? window.ALL_BUSES : [])
        .filter(b => b && b.activeTripId != null && Number(b.activeRouteId) === rId);
    const liveActiveBusMatch = pickBestFreshActiveBus(routeActiveBuses) || routeActiveBuses[0] || null;
    let activeBusOpt = null;
    if (busSelect) {
        for (let i = 0; i < busSelect.options.length; i++) {
            const opt = busSelect.options[i];
            if ((liveActiveBusMatch && parseInt(opt.value) === Number(liveActiveBusMatch.id))
                    || (parseInt(opt.getAttribute('data-route-id')) === rId && opt.getAttribute('data-active') === 'true')) {
                activeBusOpt = opt;
                break;
            }
        }
    }

    const busId = liveActiveBusMatch
        ? Number(liveActiveBusMatch.id)
        : (activeBusOpt
            ? parseInt(activeBusOpt.value)
            : (routeData && routeData.assignedBusId ? routeData.assignedBusId : (ROUTE_DIRECTORY[rId] ? ROUTE_DIRECTORY[rId].defaultBusId : rId)));
    const busNumber = activeBusOpt
        ? (activeBusOpt.getAttribute('data-number') || `Bus #${busId}`)
        : (routeData && routeData.assignedBusNumber ? routeData.assignedBusNumber : (routeData && routeData.busNumber ? routeData.busNumber : `Bus #${busId}`));
    const busName = activeBusOpt
        ? (activeBusOpt.getAttribute('data-name') || 'College Express')
        : (routeData && routeData.assignedBusName ? routeData.assignedBusName : 'College Express');
    const driverName = (activeBusOpt && activeBusOpt.getAttribute('data-driver-name') && activeBusOpt.getAttribute('data-driver-name') !== 'Not Assigned')
        ? activeBusOpt.getAttribute('data-driver-name')
        : (routeData && routeData.assignedDriverName ? routeData.assignedDriverName : 'Not Assigned');
    const driverPhone = (activeBusOpt && activeBusOpt.getAttribute('data-driver-phone') && activeBusOpt.getAttribute('data-driver-phone') !== 'N/A')
        ? activeBusOpt.getAttribute('data-driver-phone')
        : (routeData && routeData.assignedDriverPhone ? routeData.assignedDriverPhone : '');
    const departureTime = routeData && routeData.departureTime ? routeData.departureTime : '08:00 AM';
    const arrivalTime = routeData && routeData.estimatedArrivalTime ? routeData.estimatedArrivalTime : '09:00 AM';
    const isActiveTrip = activeBusOpt != null;

    currentBusId = busId;

    // 2. Update Bus and Driver Details Display Cards
    const dispBusNum = document.getElementById('dispBusNumber');
    const dispBName = document.getElementById('dispBusName');
    const dispRName = document.getElementById('dispRouteName');
    const dispDName = document.getElementById('dispDriverName');
    const dispDPhone = document.getElementById('dispDriverPhone');
    const dispDPhoneLink = document.getElementById('dispDriverPhoneLink');
    const statusBadge = document.getElementById('busTripStatusBadge');

    if (dispBusNum) dispBusNum.innerText = busNumber;
    if (dispBName) dispBName.innerText = busName;
    if (dispRName) dispRName.innerText = routeName;
    if (dispDName) dispDName.innerText = driverName;
    if (dispDPhone) dispDPhone.innerText = driverPhone || (driverName !== 'Not Assigned' ? 'Available on duty' : 'N/A');
    if (dispDPhoneLink) dispDPhoneLink.href = driverPhone ? `tel:${driverPhone}` : '#';
    if (statusBadge) {
        statusBadge.className = isActiveTrip ? 'badge badge-success pulse-badge' : 'badge badge-secondary';
        statusBadge.innerText = isActiveTrip ? 'Active On-Trip' : 'Inactive / Idle';
    }

    // Update underlying busSelect
    if (busSelect) {
        busSelect.value = String(busId);
    }

    // 3. Fetch all stops belonging to this route
    let stops = null;
    try {
        const stopsResp = await fetch(`/api/routes/${rId}/stops`);
        const stopsData = await stopsResp.json();
        if (stopsData && stopsData.success && stopsData.stops && stopsData.stops.length > 0) {
            stops = stopsData.stops;
        }
    } catch (e) {
        console.warn('[Error fetching route stops]:', e);
    }

    if (!stops || stops.length === 0) {
        if (routeData && routeData.stops && routeData.stops.length > 0) {
            stops = routeData.stops;
        } else if (FALLBACK_ROUTE_STOPS && FALLBACK_ROUTE_STOPS[rId]) {
            stops = JSON.parse(JSON.stringify(FALLBACK_ROUTE_STOPS[rId]));
        }
    }

    if (stops && stops.length > 0) {
        stops.forEach((s, idx) => {
            s.displayOrder = s.stopOrder != null ? s.stopOrder : (idx + 1);
        });
        currentRouteStops = stops;
        window.currentRouteStops = stops;
        window.activeRouteStopsForward = JSON.parse(JSON.stringify(stops));
        currentDirection = 'forward';
    }

    // 4. Populate BOTH Starting Location (#boardingPointSelect) & Destination (#destinationSelect)
    const defaultStartName = (stops && stops.length > 0) ? (stops[0].stopName || stops[0].stop_name) : startPoint;
    const defaultDestName = (stops && stops.length > 0) ? (stops[stops.length - 1].stopName || stops[stops.length - 1].stop_name) : destination;

    const boardingSelect = document.getElementById('boardingPointSelect');
    populateRouteStopSelect(boardingSelect, stops, '-- Select Starting Location --', defaultStartName);
    selectedBoardingPoint = boardingSelect ? boardingSelect.value : defaultStartName;

    const destSelect = document.getElementById('destinationSelect');
    populateRouteStopSelect(destSelect, stops, '-- Select Destination --', defaultDestName);
    selectedDestination = destSelect ? destSelect.value : defaultDestName;

    // 5. Update Route Confirmation Box
    const confirmBox = document.getElementById('routeConfirmationBox');
    const confirmSubtitle = document.getElementById('routeConfirmSubtitle');
    const directionBadge = document.getElementById('routeDirectionBadge');
    if (confirmBox) confirmBox.style.display = 'flex';
    if (confirmSubtitle) confirmSubtitle.innerText = `${routeName} [Bus: ${busNumber}]`;
    if (directionBadge) directionBadge.innerHTML = `<i class="fa-solid fa-arrow-right-long"></i> Towards ${destination}`;

    currentResolvedRoute = {
        routeId: rId,
        direction: 'forward',
        routeName: routeName,
        busId: busId,
        source: startPoint,
        destination: destination,
        departureTime: departureTime,
        estimatedArrivalTime: arrivalTime
    };
    window.currentResolvedRoute = currentResolvedRoute;

    // 6. Clear old map layers and re-render Timeline and Map
    clearRouteAndStops();

    if (stops && stops.length > 0) {
        renderTransitStationTimeline(stops, routeName);
        renderRouteStopsTimeline(stops);
        populateStopDropdown(stops);
        populateAlarmStopDropdown(stops);
        renderAllRoutesOverviewOnStudentMap();
        renderRouteStops(stops);
        renderRoutePolyline(stops);

        // Default ETA preview until live GPS determines upcoming approaching stop
        const firstStopId = stops[0].id;
        selectStopForEta(firstStopId, false);
    }

    // Reveal the route stops timeline card only when a user selects a route/bus
    const timelineCard = document.getElementById('timelineViewCard');
    if (timelineCard) timelineCard.style.display = 'block';

    // 7. Start live GPS polling
    if (pollingInterval) {
        clearInterval(pollingInterval);
        pollingInterval = null;
    }
    pollBusLocation(true);
    pollingInterval = setInterval(() => {
        pollBusLocation(false);
    }, 2000);

    showToast(`Loaded ${routeName} (Bus: ${busNumber})`);
}
window.onStudentRouteSelect = onStudentRouteSelect;

/**
 * Determine whether a bus object has an active trip, valid route, and fresh (non-stale) GPS telemetry
 */
function isFreshActiveBus(b) {
    if (!b || b.activeTripId == null || b.activeRouteId == null) return false;
    if (b.category && String(b.category).toLowerCase() !== 'college') return false;
    return b.hasLiveGps === true && b.gpsStale === false;
}

/**
 * Pick the active bus with the most recent non-stale GPS update; returns null if none is fresh.
 */
function pickBestFreshActiveBus(buses) {
    if (!Array.isArray(buses)) return null;
    const fresh = buses.filter(isFreshActiveBus);
    if (fresh.length === 0) return null;
    fresh.sort((a, b) => {
        const tsDiff = Number(b.lastGpsTimestampMs || 0) - Number(a.lastGpsTimestampMs || 0);
        if (tsDiff !== 0) return tsDiff;
        return Number(a.gpsAgeSeconds ?? 999999) - Number(b.gpsAgeSeconds ?? 999999);
    });
    return fresh[0];
}
window.isFreshActiveBus = isFreshActiveBus;
window.pickBestFreshActiveBus = pickBestFreshActiveBus;

/**
 * Initialize Destination-Based Route Selector with intelligent defaults
 */
let isFleetSyncInFlight = false;
let isPollInFlight = false;

async function refreshLiveBusDirectory() {
    if (isFleetSyncInFlight) return window.ALL_BUSES || [];
    isFleetSyncInFlight = true;
    try {
        const resp = await fetch('/api/buses', { cache: 'no-store' });
        const data = await resp.json();
        if (!data || !data.success || !Array.isArray(data.buses)) return [];

        window.ALL_BUSES = data.buses;
        const busSelect = document.getElementById('busSelect');
        if (busSelect) {
            data.buses.forEach(b => {
                let opt = null;
                for (let i = 0; i < busSelect.options.length; i++) {
                    if (parseInt(busSelect.options[i].value) === b.id) {
                        opt = busSelect.options[i];
                        break;
                    }
                }
                if (opt) {
                    const isAct = b.activeTripId != null;
                    const isFresh = isFreshActiveBus(b);
                    opt.setAttribute('data-active', isAct ? 'true' : 'false');
                    opt.setAttribute('data-fresh-gps', isFresh ? 'true' : 'false');
                    opt.setAttribute('data-route-id', b.activeRouteId != null ? String(b.activeRouteId) : (b.assignedRouteId != null ? String(b.assignedRouteId) : ''));
                    opt.setAttribute('data-route-name', b.activeRouteName || b.assignedRouteName || 'Not on active trip');
                    opt.setAttribute('data-driver-name', b.activeDriverName || 'Not Assigned');
                    opt.setAttribute('data-driver-phone', b.activeDriverPhone || 'N/A');
                    const stateLabel = isAct ? (isFresh ? ' (Live GPS)' : ' (Active - Waiting GPS)') : ' (Idle)';
                    opt.textContent = `${b.busNumber} - ${b.busName}${stateLabel}`;
                }
            });
        }

        if (window.StudentMapEngine && typeof window.StudentMapEngine.updateLiveFleetMarkers === 'function') {
            window.StudentMapEngine.updateLiveFleetMarkers(data.buses);
        }

        // Only sync active route stops if student is already tracking a specific bus
        if (currentBusId != null) {
            const bestFreshBus = pickBestFreshActiveBus(data.buses);
            if (bestFreshBus && Number(currentBusId) === Number(bestFreshBus.id)
                    && bestFreshBus.activeRouteId != null
                    && Number(currentRouteId) !== Number(bestFreshBus.activeRouteId)) {
                currentRouteId = Number(bestFreshBus.activeRouteId);
                const routeSelect = document.getElementById('routeDropdownSelect');
                if (routeSelect) routeSelect.value = String(currentRouteId);
                await syncActiveTripRouteStops(currentBusId, currentRouteId, bestFreshBus.activeRouteName || null);
            }
        } else {
            const freshBuses = data.buses.filter(isFreshActiveBus);
            const activeCount = data.buses.filter(b => b && b.activeTripId != null).length;
            const lastUpd = document.getElementById('lastUpdatedTime');
            const banner = document.getElementById('gpsStatusBanner');
            const dot = document.getElementById('gpsPulseDot');
            const statusText = document.getElementById('gpsStatusText');
            if (freshBuses.length > 0) {
                const newest = pickBestFreshActiveBus(freshBuses) || freshBuses[0];
                const ageTxt = newest.timeAgo || (newest.gpsAgeSeconds != null ? formatStudentAgeText(newest.gpsAgeSeconds) : 'just now');
                if (lastUpd) lastUpd.innerText = newest.lastGpsTimestampMs ? `${formatStudentClockTime(newest.lastGpsTimestampMs)} (${ageTxt})` : ageTxt;
                if (banner) banner.className = 'gps-status-banner status-active';
                if (dot) dot.className = 'status-indicator-dot dot-active';
                if (statusText && !(window.StudentMapEngine && window.StudentMapEngine.getStartLocation && window.StudentMapEngine.getSelectedDestination && window.StudentMapEngine.getStartLocation() && window.StudentMapEngine.getSelectedDestination())) {
                    statusText.innerText = `Live GPS Active — ${freshBuses.length} college bus(es) streaming coordinates (${ageTxt})`;
                }
            } else if (activeCount > 0 && statusText && !(window.StudentMapEngine && window.StudentMapEngine.getStartLocation && window.StudentMapEngine.getSelectedDestination && window.StudentMapEngine.getStartLocation() && window.StudentMapEngine.getSelectedDestination())) {
                if (banner) banner.className = 'gps-status-banner status-stale';
                if (dot) dot.className = 'status-indicator-dot dot-stale';
                statusText.innerText = `${activeCount} active trip(s) waiting for fresh driver GPS...`;
            }
        }
        return data.buses;
    } catch (e) {
        return [];
    } finally {
        isFleetSyncInFlight = false;
    }
}

function startActiveFleetSync() {
    if (!fleetSyncInterval) {
        fleetSyncInterval = setInterval(refreshLiveBusDirectory, 2000);
    }
    if (window.FirebaseGpsSync && !allBusesUnsubscribe && typeof window.FirebaseGpsSync.subscribeAllBuses === 'function') {
        window.FirebaseGpsSync.subscribeAllBuses((evt) => {
            if (!evt) return;
            const evtBusId = Number(evt.bus_id || evt.busId);
            if (!evtBusId) return;

            if (Array.isArray(window.ALL_BUSES)) {
                const targetBus = window.ALL_BUSES.find(b => Number(b.id) === evtBusId);
                if (targetBus) {
                    if (evt.trip_ended) {
                        targetBus.activeTripId = null;
                        targetBus.hasLiveGps = false;
                        targetBus.gpsStale = true;
                        targetBus.latitude = null;
                        targetBus.longitude = null;
                    } else if (evt.latitude != null && evt.longitude != null) {
                        targetBus.activeTripId = evt.trip_id || evt.tripId || targetBus.activeTripId;
                        targetBus.activeRouteId = evt.route_id || evt.routeId || targetBus.activeRouteId;
                        targetBus.activeRouteName = evt.route_name || evt.routeName || targetBus.activeRouteName;
                        targetBus.hasLiveGps = true;
                        targetBus.gpsStale = Boolean(evt.is_stale);
                        targetBus.latitude = evt.latitude;
                        targetBus.longitude = evt.longitude;
                        targetBus.speed = evt.speed != null ? evt.speed : 0;
                        targetBus.accuracy = evt.accuracy;
                        targetBus.timeAgo = evt.time_ago || 'just now';
                        targetBus.lastGpsTimestampMs = Date.now();
                    }
                }
            }

            if (window.StudentMapEngine && typeof window.StudentMapEngine.updateLiveFleetFromEvent === 'function') {
                window.StudentMapEngine.updateLiveFleetFromEvent(evt);
            }

            if (evt.trip_ended) {
                refreshLiveBusDirectory();
                return;
            }

            if (currentBusId == null) {
                const lastUpd = document.getElementById('lastUpdatedTime');
                const banner = document.getElementById('gpsStatusBanner');
                const dot = document.getElementById('gpsPulseDot');
                if (lastUpd) lastUpd.innerText = `${formatStudentClockTime(Date.now())} (just now)`;
                if (banner) banner.className = 'gps-status-banner status-active';
                if (dot) dot.className = 'status-indicator-dot dot-active';
            }
        }).then(unsub => {
            allBusesUnsubscribe = unsub;
        });
    }
}

async function loadCatalogStopsDirectory() {
    const mapByNorm = new Map();
    const upsert = (name, lat, lon, routeTag) => {
        if (!name || !String(name).trim()) return;
        const clean = String(name).trim();
        const norm = clean.toLowerCase();
        const existing = mapByNorm.get(norm);
        const nLat = lat != null ? parseFloat(lat) : null;
        const nLon = lon != null ? parseFloat(lon) : null;
        if (!existing) {
            mapByNorm.set(norm, {
                stopName: clean,
                latitude: Number.isFinite(nLat) ? nLat : null,
                longitude: Number.isFinite(nLon) ? nLon : null,
                subtitle: routeTag || 'Database Stop'
            });
        } else {
            if (existing.latitude == null && Number.isFinite(nLat)) existing.latitude = nLat;
            if (existing.longitude == null && Number.isFinite(nLon)) existing.longitude = nLon;
        }
    };

    try {
        const resp = await fetch('/api/stops/catalog?q=');
        const data = await resp.json();
        if (data && data.success && Array.isArray(data.stops)) {
            data.stops.forEach(s => upsert(s.stop_name || s.stopName, s.latitude, s.longitude, 'Saved Database Stop'));
        }
    } catch (e) {
        console.warn('[Catalog stops notice]:', e);
    }

    if (Array.isArray(window.ALL_ROUTES)) {
        window.ALL_ROUTES.forEach(rt => {
            const rLabel = rt.routeName || `Route ${rt.id}`;
            (rt.stops || []).forEach(s => upsert(s.stopName || s.stop_name, s.latitude, s.longitude, rLabel));
        });
    }
    Object.values(FALLBACK_ROUTE_STOPS || {}).forEach(arr => {
        (arr || []).forEach(s => upsert(s.stopName || s.stop_name, s.latitude, s.longitude, 'Route Stop'));
    });

    window.ALL_CATALOG_STOPS = Array.from(mapByNorm.values());
    return window.ALL_CATALOG_STOPS;
}

async function initDestinationRouteSelector() {
    // Load stop catalog & live bus directory in background WITHOUT auto-selecting any route or starting location.
    loadCatalogStopsDirectory();
    startActiveFleetSync();
    await refreshLiveBusDirectory();

    const destSelect = document.getElementById('destinationSelect');
    const boardingSelect = document.getElementById('boardingPointSelect');
    if (boardingSelect) {
        boardingSelect.disabled = false;
        boardingSelect.value = '';
    }
    if (destSelect) {
        destSelect.disabled = false;
        destSelect.value = '';
    }
    selectedBoardingPoint = '';
    selectedDestination = '';
}

/**
 * Helper to populate a stop selector (supports both <select> and searchable <input> combobox)
 */
function populateRouteStopSelect(selectEl, stops, placeholderText, selectedValue) {
    if (!selectEl) return;
    if (selectEl.tagName === 'SELECT') {
        selectEl.innerHTML = `<option value="">${escapeHtml(placeholderText)}</option>`;
        if (stops && stops.length > 0) {
            stops.forEach((s, idx) => {
                const opt = document.createElement('option');
                const name = s.stopName || s.stop_name;
                opt.value = name;
                opt.dataset.stopId = s.id;
                opt.innerText = `Stop #${s.displayOrder || (idx + 1)}: ${name}`;
                selectEl.appendChild(opt);
            });
        }
        if (selectedValue) {
            ensureOptionExists(selectEl, selectedValue, selectedValue);
            selectEl.value = selectedValue;
        } else {
            selectEl.value = '';
        }
    } else {
        window.ROUTE_STOP_OPTIONS[selectEl.id] = Array.isArray(stops) ? stops : [];
        if (placeholderText) selectEl.placeholder = placeholderText.replace(/^--\s*|\s*--$/g, '');
        selectEl.value = selectedValue || '';
    }
}

/**
 * Helper to ensure an option exists inside a select element (no-op on text input)
 */
function ensureOptionExists(selectEl, value, text, stopId) {
    if (!selectEl) return null;
    if (selectEl.tagName !== 'SELECT') {
        return { value };
    }
    for (let i = 0; i < selectEl.options.length; i++) {
        if (selectEl.options[i].value === value) {
            return selectEl.options[i];
        }
    }
    const opt = document.createElement('option');
    opt.value = value;
    opt.innerText = text || value;
    if (stopId) opt.dataset.stopId = stopId;
    selectEl.appendChild(opt);
    return opt;
}

function applyStudentJourneyDirection(startName, destName) {
    const forwardStops = window.activeRouteStopsForward && window.activeRouteStopsForward.length > 0
        ? window.activeRouteStopsForward
        : currentRouteStops;
    if (!forwardStops || forwardStops.length === 0) return;

    const rId = currentRouteId || 10;
    const routeObj = (window.ALL_ROUTES && window.ALL_ROUTES.length > 0)
        ? window.ALL_ROUTES.find(r => r.id === rId)
        : null;
    const rName = routeObj ? (routeObj.routeName || `Route ${rId}`) : (currentResolvedRoute ? currentResolvedRoute.routeName : `Route ${rId}`);
    const busNum = (routeObj && routeObj.assignedBusNumber) ? routeObj.assignedBusNumber : (currentResolvedRoute ? (currentResolvedRoute.busNumber || `Bus #${rId}`) : `Bus #${rId}`);

    const idxStart = forwardStops.findIndex(s => (s.stopName || s.stop_name) === startName);
    const idxDest = forwardStops.findIndex(s => (s.stopName || s.stop_name) === destName);

    const isReverse = (idxStart >= 0 && idxDest >= 0 && idxStart > idxDest) ||
                      (idxStart === forwardStops.length - 1 && destName && destName !== startName);

    currentDirection = isReverse ? 'reverse' : 'forward';

    const confirmBox = document.getElementById('routeConfirmationBox');
    const confirmSubtitle = document.getElementById('routeConfirmSubtitle');
    const directionBadge = document.getElementById('routeDirectionBadge');

    if (isReverse) {
        const returnStops = JSON.parse(JSON.stringify(forwardStops)).reverse();
        returnStops.forEach((s, idx) => { s.displayOrder = idx + 1; });
        currentRouteStops = returnStops;
        window.currentRouteStops = returnStops;

        if (confirmBox) confirmBox.style.display = 'flex';
        if (confirmSubtitle) confirmSubtitle.innerText = `${rName} [Bus: ${busNum}] (Return Journey)`;
        if (directionBadge) {
            directionBadge.innerHTML = `<i class="fa-solid fa-arrow-left-long"></i> Towards ${destName || 'Drop-off Stop'} (Return Journey)`;
            directionBadge.style.background = '#fef3c7';
            directionBadge.style.color = '#92400e';
            directionBadge.style.borderColor = '#fde68a';
        }
        renderTransitStationTimeline(returnStops, `${rName} (Return Journey)`);
        renderRouteStopsTimeline(returnStops);
        renderRouteStops(returnStops);
        renderRoutePolyline(returnStops);
    } else {
        const orderedStops = JSON.parse(JSON.stringify(forwardStops));
        orderedStops.forEach((s, idx) => { s.displayOrder = idx + 1; });
        currentRouteStops = orderedStops;
        window.currentRouteStops = orderedStops;

        if (confirmBox) confirmBox.style.display = 'flex';
        if (confirmSubtitle) confirmSubtitle.innerText = `${rName} [Bus: ${busNum}]`;
        if (directionBadge) {
            directionBadge.innerHTML = `<i class="fa-solid fa-arrow-right-long"></i> Towards ${destName || 'Campus'}`;
            directionBadge.style.background = '#ecfdf5';
            directionBadge.style.color = '#047857';
            directionBadge.style.borderColor = '#a7f3d0';
        }
        renderTransitStationTimeline(orderedStops, rName);
        renderRouteStopsTimeline(orderedStops);
        renderRouteStops(orderedStops);
        renderRoutePolyline(orderedStops);
    }
}

/**
 * Handle Destination Selection Change (Field B: Destination)
 */
function onDestinationChange(dest) {
    selectedDestination = dest;
    const destSelect = document.getElementById('destinationSelect');
    const boardingSelect = document.getElementById('boardingPointSelect');
    if (destSelect && destSelect.value !== dest) {
        destSelect.value = dest;
    }

    const fromVal = boardingSelect ? boardingSelect.value : selectedBoardingPoint;
    const prevRouteId = currentRouteId;
    checkAndResolveRoute();
    const resolvedRouteId = currentResolvedRoute ? currentResolvedRoute.routeId : prevRouteId;

    if (resolvedRouteId && resolvedRouteId !== prevRouteId) {
        trackSelectedRouteBus();
        return;
    }

    if (currentRouteStops && currentRouteStops.length > 0 && dest) {
        applyStudentJourneyDirection(fromVal, dest);
        const targetStop = currentRouteStops.find(s => (s.stopName || s.stop_name) === dest);
        if (targetStop) selectStopForEta(targetStop.id);
    }
    trackSelectedRouteBus();
}

/**
 * Handle Starting Location Selection Change (Field A: Starting Location)
 */
function onBoardingPointChange(point) {
    selectedBoardingPoint = point;
    const destSelect = document.getElementById('destinationSelect');
    const toVal = destSelect ? destSelect.value : selectedDestination;
    const prevRouteId = currentRouteId;

    checkAndResolveRoute();
    const resolvedRouteId = currentResolvedRoute ? currentResolvedRoute.routeId : prevRouteId;
    if (resolvedRouteId && resolvedRouteId !== prevRouteId) {
        trackSelectedRouteBus();
        return;
    }

    if (currentRouteStops && currentRouteStops.length > 0 && point) {
        applyStudentJourneyDirection(point, toVal);
        const match = currentRouteStops.find(s => (s.stopName || s.stop_name) === point);
        if (match) selectStopForEta(match.id);
    }
    if (point) showToast(`Starting Location: ${point}`);
}

/**
 * Swap Starting Location and Destination cleanly while keeping all stops selectable
 */
function swapFromAndTo() {
    const destSelect = document.getElementById('destinationSelect');
    const boardingSelect = document.getElementById('boardingPointSelect');
    if (!destSelect || !boardingSelect) return;

    const swapBtn = document.getElementById('wmtSwapBtn');
    if (swapBtn) {
        swapBtn.classList.add('swap-spinning');
        setTimeout(() => swapBtn.classList.remove('swap-spinning'), 400);
    }

    const forwardStops = window.activeRouteStopsForward && window.activeRouteStopsForward.length > 0
        ? window.activeRouteStopsForward
        : currentRouteStops;

    const oldFrom = (boardingSelect.value || selectedBoardingPoint || '').trim();
    const oldTo = (destSelect.value || selectedDestination || '').trim();

    let newFrom = oldTo;
    let newTo = oldFrom;
    if (!newFrom && forwardStops && forwardStops.length > 0) {
        newFrom = forwardStops[forwardStops.length - 1].stopName || forwardStops[forwardStops.length - 1].stop_name;
    }
    if (!newTo && forwardStops && forwardStops.length > 0) {
        newTo = forwardStops[0].stopName || forwardStops[0].stop_name;
    }

    populateRouteStopSelect(boardingSelect, forwardStops, '-- Select Starting Location --', newFrom);
    populateRouteStopSelect(destSelect, forwardStops, '-- Select Destination --', newTo);

    selectedBoardingPoint = boardingSelect.value;
    window.selectedBoardingPoint = selectedBoardingPoint;
    selectedDestination = destSelect.value;
    window.selectedDestination = selectedDestination;

    showToast(`Swapped: ${selectedBoardingPoint || 'Start'} ➔ ${selectedDestination || 'Destination'}`);
    trackSelectedRouteBus();
}

function getComboboxRefs(kind) {
    const isFrom = kind === 'from';
    return {
        kind,
        isFrom,
        input: document.getElementById(isFrom ? 'boardingPointSelect' : 'destinationSelect'),
        dropdown: document.getElementById(isFrom ? 'fromStopDropdown' : 'toStopDropdown')
    };
}

function closeAllStopComboboxes() {
    document.querySelectorAll('.wmt-stop-dropdown.open').forEach(el => el.classList.remove('open'));
}

function openStopCombobox(kind) {
    const otherKind = kind === 'from' ? 'to' : 'from';
    const otherRefs = getComboboxRefs(otherKind);
    if (otherRefs.dropdown) otherRefs.dropdown.classList.remove('open');

    const { input, dropdown } = getComboboxRefs(kind);
    if (!input || !dropdown) return;
    if (!window.ALL_CATALOG_STOPS || window.ALL_CATALOG_STOPS.length === 0) {
        loadCatalogStopsDirectory().then(() => renderStopComboboxOptions(kind, ''));
    }
    // Show full stop list cleanly on initial focus/click, or filter by current typed text if empty/active
    renderStopComboboxOptions(kind, comboboxSuppressFilterOnce[kind] ? '' : (input.value || '').trim());
    comboboxSuppressFilterOnce[kind] = false;
    dropdown.classList.add('open');
}

function toggleStopCombobox(kind) {
    const { input, dropdown } = getComboboxRefs(kind);
    if (!input || !dropdown) return;
    if (dropdown.classList.contains('open')) {
        dropdown.classList.remove('open');
    } else {
        comboboxSuppressFilterOnce[kind] = true;
        input.focus();
        openStopCombobox(kind);
    }
}

function renderStopComboboxOptions(kind, rawQuery) {
    const { input, dropdown } = getComboboxRefs(kind);
    if (!input || !dropdown) return;

    const query = (rawQuery || '').trim();
    const qLower = query.toLowerCase();
    const routeStops = Array.isArray(window.ROUTE_STOP_OPTIONS[input.id]) && window.ROUTE_STOP_OPTIONS[input.id].length > 0
        ? window.ROUTE_STOP_OPTIONS[input.id]
        : (currentRouteStops || []);

    const seenNorm = new Set();
    const routeMatches = [];
    const catalogMatches = [];

    routeStops.forEach((s, idx) => {
        const name = (s.stopName || s.stop_name || '').trim();
        if (!name) return;
        const norm = name.toLowerCase();
        if (qLower && !norm.includes(qLower)) return;
        if (seenNorm.has(norm)) return;
        seenNorm.add(norm);
        routeMatches.push({
            stopName: name,
            latitude: s.latitude != null ? parseFloat(s.latitude) : null,
            longitude: s.longitude != null ? parseFloat(s.longitude) : null,
            badge: `Stop #${s.displayOrder || (idx + 1)}`,
            source: 'route'
        });
    });

    const catalogList = Array.isArray(window.ALL_CATALOG_STOPS) ? window.ALL_CATALOG_STOPS : [];
    catalogList.forEach(s => {
        const name = (s.stopName || '').trim();
        if (!name) return;
        const norm = name.toLowerCase();
        if (seenNorm.has(norm)) return;
        if (qLower && !norm.includes(qLower)) return;
        seenNorm.add(norm);
        catalogMatches.push({
            stopName: name,
            latitude: s.latitude,
            longitude: s.longitude,
            badge: s.subtitle || 'DB Stop',
            source: 'catalog'
        });
    });

    const geoMatches = (comboboxGeoResults[kind] || []).filter(g => g.stop_name && !seenNorm.has(g.stop_name.trim().toLowerCase()));
    const exactMatchExists = qLower && seenNorm.has(qLower);

    let html = '';
    if (routeMatches.length > 0) {
        html += `<div class="wmt-stop-group-hdr">Current Route Stops</div>`;
        routeMatches.forEach(item => {
            html += buildStopOptHtml(kind, item.stopName, item.badge, item.latitude, item.longitude, false);
        });
    }
    if (catalogMatches.length > 0) {
        html += `<div class="wmt-stop-group-hdr">All Database Stops (${catalogMatches.length})</div>`;
        catalogMatches.slice(0, 60).forEach(item => {
            html += buildStopOptHtml(kind, item.stopName, item.badge, item.latitude, item.longitude, false);
        });
    }
    if (geoMatches.length > 0) {
        html += `<div class="wmt-stop-group-hdr">Map Place Matches (Select to Save to DB)</div>`;
        geoMatches.forEach(item => {
            html += buildStopOptHtml(kind, item.stop_name, item.subtitle || 'Save to DB', item.latitude, item.longitude, true);
        });
    }
    if (query.length >= 2 && !exactMatchExists) {
        html += `<div class="wmt-stop-group-hdr">Custom Location</div>`;
        html += buildStopOptHtml(kind, query, '+ Add & save stop to database', null, null, true);
    }
    if (!html) {
        html = `<div class="p-3 text-muted small text-center">Type any stop name or place to search &amp; save to database...</div>`;
    }
    dropdown.innerHTML = html;
}

function buildStopOptHtml(kind, name, badge, lat, lon, saveToDb) {
    const esc = escapeHtml;
    const latAttr = lat != null && Number.isFinite(Number(lat)) ? Number(lat) : '';
    const lonAttr = lon != null && Number.isFinite(Number(lon)) ? Number(lon) : '';
    const icon = saveToDb ? '<i class="fa-solid fa-plus-circle text-primary me-1"></i>' : '<i class="fa-solid fa-location-dot text-success me-1"></i>';
    return `
        <div class="wmt-stop-opt"
             data-kind="${esc(kind)}"
             data-name="${esc(name)}"
             data-lat="${esc(String(latAttr))}"
             data-lon="${esc(String(lonAttr))}"
             data-save="${saveToDb ? 'true' : 'false'}"
             onmousedown="event.preventDefault(); selectStopFromComboboxEl(this);">
            <div>
                <div class="wmt-stop-opt-title">${icon}${esc(name)}</div>
                <div class="wmt-stop-opt-sub">${esc(badge || '')}</div>
            </div>
        </div>
    `;
}

async function selectStopFromComboboxEl(el) {
    if (!el) return;
    const kind = el.dataset.kind;
    const name = el.dataset.name || '';
    const lat = el.dataset.lat ? parseFloat(el.dataset.lat) : null;
    const lon = el.dataset.lon ? parseFloat(el.dataset.lon) : null;
    const saveToDb = el.dataset.save === 'true';
    await selectStopFromCombobox(kind, name, lat, lon, saveToDb);
}

async function selectStopFromCombobox(kind, name, lat, lon, saveToDb) {
    const { input, dropdown } = getComboboxRefs(kind);
    if (!input) return;

    let finalName = (name || '').trim();
    if (!finalName) return;

    if (saveToDb) {
        try {
            const payload = { stop_name: finalName };
            if (lat != null && Number.isFinite(lat) && lon != null && Number.isFinite(lon)) {
                payload.latitude = lat;
                payload.longitude = lon;
            }
            const resp = await fetch('/api/stops/custom', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(payload)
            });
            const data = await resp.json();
            if (!resp.ok || !data.success) {
                showToast((data && data.error) || 'Could not locate or save stop. Try selecting a suggested place.');
                return;
            }
            finalName = data.stop_name || finalName;
            if (!Array.isArray(window.ALL_CATALOG_STOPS)) window.ALL_CATALOG_STOPS = [];
            if (!window.ALL_CATALOG_STOPS.some(s => (s.stopName || '').toLowerCase() === finalName.toLowerCase())) {
                window.ALL_CATALOG_STOPS.unshift({
                    stopName: finalName,
                    latitude: data.latitude != null ? parseFloat(data.latitude) : lat,
                    longitude: data.longitude != null ? parseFloat(data.longitude) : lon,
                    subtitle: 'Saved Database Stop'
                });
            }
            showToast(data.already_existed ? `Selected stop: ${finalName}` : `Saved "${finalName}" to stop database!`);
        } catch (err) {
            console.warn('[Save custom stop error]:', err);
            showToast('Network error saving custom stop to database.');
            return;
        }
    }

    input.value = finalName;
    if (dropdown) dropdown.classList.remove('open');
    if (kind === 'from') {
        onBoardingPointChange(finalName);
    } else {
        onDestinationChange(finalName);
    }
}

function onStopComboboxInput(kind, value) {
    const { dropdown } = getComboboxRefs(kind);
    const trimmed = (value || '').trim();
    if (kind === 'from') {
        selectedBoardingPoint = trimmed;
        window.selectedBoardingPoint = trimmed;
    } else {
        selectedDestination = trimmed;
        window.selectedDestination = trimmed;
    }

    renderStopComboboxOptions(kind, trimmed);
    if (dropdown) dropdown.classList.add('open');
    checkAndResolveRoute();

    if (comboboxSearchTimers[kind]) clearTimeout(comboboxSearchTimers[kind]);
    if (trimmed.length < 2) {
        comboboxGeoResults[kind] = [];
        return;
    }

    comboboxSearchTimers[kind] = setTimeout(async () => {
        try {
            const resp = await fetch(`/api/geocode/search?q=${encodeURIComponent(trimmed)}`);
            const data = await resp.json();
            if (data && data.success && Array.isArray(data.places)) {
                comboboxGeoResults[kind] = data.places;
                const { input } = getComboboxRefs(kind);
                if (input && (input.value || '').trim() === trimmed) {
                    renderStopComboboxOptions(kind, trimmed);
                }
            }
        } catch (e) {}
    }, 320);
}

function onStopComboboxKeydown(event, kind) {
    if (!event) return;
    if (event.key === 'Escape') {
        closeAllStopComboboxes();
        return;
    }
    if (event.key === 'Enter') {
        event.preventDefault();
        const { input } = getComboboxRefs(kind);
        const val = input ? (input.value || '').trim() : '';
        if (!val) return;
        const catalogList = Array.isArray(window.ALL_CATALOG_STOPS) ? window.ALL_CATALOG_STOPS : [];
        const exact = catalogList.find(s => (s.stopName || '').toLowerCase() === val.toLowerCase());
        if (exact) {
            selectStopFromCombobox(kind, exact.stopName, exact.latitude, exact.longitude, false);
        } else {
            const firstGeo = (comboboxGeoResults[kind] && comboboxGeoResults[kind].length > 0) ? comboboxGeoResults[kind][0] : null;
            selectStopFromCombobox(kind, val, firstGeo ? firstGeo.latitude : null, firstGeo ? firstGeo.longitude : null, true);
        }
    }
}

document.addEventListener('click', (e) => {
    if (!e.target.closest('.wmt-input-row')) {
        closeAllStopComboboxes();
    }
});

window.openStopCombobox = openStopCombobox;
window.toggleStopCombobox = toggleStopCombobox;
window.onStopComboboxInput = onStopComboboxInput;
window.onStopComboboxKeydown = onStopComboboxKeydown;
window.selectStopFromComboboxEl = selectStopFromComboboxEl;

/**
 * Clear Starting Location Input
 */
function clearFromInput() {
    const sel = document.getElementById('boardingPointSelect');
    if (sel) {
        sel.value = '';
        selectedBoardingPoint = '';
        window.selectedBoardingPoint = '';
        comboboxGeoResults.from = [];
        checkAndResolveRoute();
        sel.focus();
        openStopCombobox('from');
    }
}

/**
 * Clear Destination Input
 */
function clearToInput() {
    const sel = document.getElementById('destinationSelect');
    if (sel) {
        sel.value = '';
        selectedDestination = '';
        window.selectedDestination = '';
        comboboxGeoResults.to = [];
        checkAndResolveRoute();
        sel.focus();
        openStopCombobox('to');
    }
}

/**
 * Voice Search Destination Handler
 */
let activeSpeechRecognition = null;

function toggleVoiceSearch() {
    const modal = document.getElementById('voiceSearchModal');
    if (modal) modal.classList.add('active');

    const statusTitle = document.getElementById('voiceStatusTitle');
    const transcriptText = document.getElementById('voiceTranscriptText');
    if (statusTitle) statusTitle.textContent = 'Listening for Stop Name...';
    if (transcriptText) transcriptText.textContent = 'Speak clearly (e.g. "KSRTC", "Vidyanagar", "Railway Station", "PESITM")';

    const SpeechRec = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SpeechRec) {
        if (statusTitle) statusTitle.textContent = 'Voice input not supported';
        if (transcriptText) transcriptText.textContent = 'Please tap your destination from the quick buttons below:';
        return;
    }

    try {
        if (activeSpeechRecognition) {
            activeSpeechRecognition.abort();
        }
        activeSpeechRecognition = new SpeechRec();
        activeSpeechRecognition.lang = 'en-IN';
        activeSpeechRecognition.interimResults = true;

        activeSpeechRecognition.onresult = (event) => {
            let transcript = '';
            for (let i = event.resultIndex; i < event.results.length; i++) {
                transcript += event.results[i][0].transcript;
            }
            if (transcriptText) transcriptText.textContent = `You said: "${transcript}"`;

            const lower = transcript.toLowerCase();
            let matched = null;

            if (lower.includes('campus') || lower.includes('pes') || lower.includes('pesit')) {
                matched = 'PESITM Campus';
            } else if (lower.includes('ksrtc') || lower.includes('bus stand') || lower.includes('central')) {
                matched = 'Shivamogga KSRTC Bus Stand';
            } else if (lower.includes('railway') || lower.includes('station') || lower.includes('train')) {
                matched = 'Shivamogga Town Railway Station';
            } else if (lower.includes('vidya') || lower.includes('nagar')) {
                matched = 'Vidyanagar';
            } else if (lower.includes('arena') || lower.includes('koppa')) {
                matched = 'Arenakoppa';
            } else if (lower.includes('bhadra') || lower.includes('vathi')) {
                matched = 'Bhadravathi';
            } else if (lower.includes('tiptur') || lower.includes('manchen') || lower.includes('arsikere')) {
                matched = 'Tiptur (Manchenahalli Cross - 13°13\'21.0"N 76°30\'33.3"E)';
            }

            if (matched) {
                if (statusTitle) statusTitle.innerHTML = `<span class="text-success"><i class="fa-solid fa-circle-check"></i> Found: ${matched}!</span>`;
                setTimeout(() => {
                    selectStopFromVoice(matched);
                }, 800);
            }
        };

        activeSpeechRecognition.onerror = (e) => {
            console.warn('Speech recognition error:', e.error);
            if (statusTitle) statusTitle.textContent = 'Could not hear clearly';
            if (transcriptText) transcriptText.textContent = 'Tap your destination from the quick chips below:';
        };

        activeSpeechRecognition.start();
    } catch (err) {
        console.warn('Voice start error:', err);
    }
}

function selectStopFromVoice(stopName) {
    console.log('[TRANSITX] selectStopFromVoice:', stopName);
    closeAllModals();
    if (window.StudentMapEngine && typeof window.StudentMapEngine.searchAndPickDestination === 'function') {
        window.StudentMapEngine.searchAndPickDestination(stopName);
        showToast(`Searching destination: ${stopName}`);
        return;
    }
    const destInput = document.getElementById('yourDestinationInput');
    if (destInput) {
        destInput.value = stopName;
    }
    showToast(`Destination set: ${stopName}`);
}

/* ========================================================= */
/* WMT SIDEBAR DRAWER & 10 FEATURES LOGIC                    */
/* ========================================================= */

function toggleSidebar(open) {
    const sidebar = document.getElementById('wmtSidebar');
    const overlay = document.getElementById('sidebarOverlay');
    if (!sidebar || !overlay) return;

    if (open) {
        sidebar.classList.add('active');
        overlay.classList.add('active');
    } else {
        sidebar.classList.remove('active');
        overlay.classList.remove('active');
    }
}

function closeAllModals() {
    document.querySelectorAll('.wmt-modal-backdrop').forEach(m => m.classList.remove('active'));
    toggleSidebar(false);
    if (activeSpeechRecognition) {
        try { activeSpeechRecognition.abort(); } catch (e) {}
    }
}

function showToast(msg) {
    const toast = document.getElementById('wmtToast');
    const msgEl = document.getElementById('wmtToastMsg');
    if (!toast || !msgEl) return;

    msgEl.textContent = msg;
    toast.classList.add('show');
    setTimeout(() => {
        toast.classList.remove('show');
    }, 3200);
}

// 1. Language
function openLanguageModal() {
    toggleSidebar(false);
    const m = document.getElementById('languageModal');
    if (m) m.classList.add('active');
}

function setLanguage(lang) {
    const badge = document.getElementById('sideBadgeLang');
    const checkEn = document.getElementById('langCheckEn');
    const checkKn = document.getElementById('langCheckKn');
    const checkHi = document.getElementById('langCheckHi');

    if (checkEn) checkEn.style.display = lang === 'en' ? 'inline-block' : 'none';
    if (checkKn) checkKn.style.display = lang === 'kn' ? 'inline-block' : 'none';
    if (checkHi) checkHi.style.display = lang === 'hi' ? 'inline-block' : 'none';

    if (badge) {
        badge.textContent = lang.toUpperCase();
    }

    localStorage.setItem('transitx_language', lang);
    closeAllModals();
    showToast(lang === 'kn' ? 'ಭಾಷೆ: ಕನ್ನಡಕ್ಕೆ ಬದಲಾಯಿಸಲಾಗಿದೆ' : (lang === 'hi' ? 'भाषा: हिन्दी सेट की गई' : 'Language set to English'));
}

// 2. Change light/dark mode
function toggleDarkMode() {
    const isDark = document.body.classList.toggle('dark-theme');
    localStorage.setItem('transitx_theme', isDark ? 'dark' : 'light');
    updateThemeBadge(isDark);
    showToast(isDark ? 'Dark theme enabled' : 'Light theme enabled');
}

function updateThemeBadge(isDark) {
    const badge = document.getElementById('sideThemeBadge');
    const icon = document.getElementById('darkThemeIcon');
    if (badge) {
        badge.innerHTML = isDark ? '<i class="fa-solid fa-moon"></i> Dark' : '<i class="fa-solid fa-sun"></i> Light';
    }
    if (icon) {
        icon.className = isDark ? 'fa-solid fa-moon text-indigo' : 'fa-solid fa-circle-half-stroke';
    }
}

// 3. Clear Recent Searches
function clearRecentSearches() {
    localStorage.removeItem('recent_bus_searches');
    toggleSidebar(false);
    showToast('Recent search history cleared successfully!');
}

// 4. Settings
function openSettingsModal() {
    toggleSidebar(false);
    const m = document.getElementById('settingsModal');
    if (m) m.classList.add('active');
}

function saveSettings() {
    const ringtone = document.getElementById('settingRingtone')?.value;
    const dist = document.getElementById('settingAlarmDist')?.value;
    const rate = document.getElementById('settingGpsRate')?.value;

    localStorage.setItem('transitx_settings', JSON.stringify({ ringtone, dist, rate }));
    closeAllModals();
    showToast('Settings saved successfully!');
}

// 5. Share App
function openShareModal() {
    toggleSidebar(false);
    const url = window.location.origin + '/';
    const box = document.getElementById('shareUrlBox');
    const wa = document.getElementById('shareWhatsappLink');
    if (box) box.textContent = url;
    if (wa) wa.href = `https://api.whatsapp.com/send?text=Track%20PESIT%20College%20Buses%20live%20on%20TRANSITX:%20${encodeURIComponent(url)}`;

    if (navigator.share) {
        navigator.share({
            title: 'TRANSITX Bus Tracking',
            text: 'Track PESIT College Buses live on OpenStreetMap with real-time ETA!',
            url: url
        }).catch(() => {
            const m = document.getElementById('shareModal');
            if (m) m.classList.add('active');
        });
    } else {
        const m = document.getElementById('shareModal');
        if (m) m.classList.add('active');
    }
}

function copyShareLink() {
    const url = window.location.origin + '/';
    navigator.clipboard.writeText(url).then(() => {
        closeAllModals();
        showToast('Link copied to clipboard!');
    }).catch(() => {
        showToast('Share URL: ' + url);
    });
}

// 6. Rate Us
let selectedRating = 5;

function openRateModal() {
    toggleSidebar(false);
    const m = document.getElementById('rateModal');
    if (m) m.classList.add('active');
}

function setStarRating(stars) {
    selectedRating = stars;
    const icons = document.querySelectorAll('#starRatingRow i');
    icons.forEach((ic, idx) => {
        if (idx < stars) {
            ic.classList.add('active');
        } else {
            ic.classList.remove('active');
        }
    });
}

function submitRating() {
    closeAllModals();
    showToast(`Thank you! Rated ${selectedRating} out of 5 stars ⭐`);
}

// 7. Report Issue
function openReportModal() {
    toggleSidebar(false);
    const m = document.getElementById('reportModal');
    if (m) m.classList.add('active');
}

function submitReport() {
    const bus = document.getElementById('reportBusInput')?.value || 'General';
    const cat = document.getElementById('reportCategory')?.value;
    closeAllModals();
    showToast(`Issue reported for ${bus}. Transport coordinators notified!`);
}

// 8. Suggest a Feature
function openSuggestModal() {
    toggleSidebar(false);
    const m = document.getElementById('suggestModal');
    if (m) m.classList.add('active');
}

function submitSuggestion() {
    closeAllModals();
    showToast('Thank you! Feature suggestion received.');
}

// 9. View all Alerts
function openAlertsModal() {
    toggleSidebar(false);
    const m = document.getElementById('alertsModal');
    if (m) m.classList.add('active');
}

// 10. How to use this app
function openHelpModal() {
    toggleSidebar(false);
    const m = document.getElementById('helpModal');
    if (m) m.classList.add('active');
}

// Attach all functions to window for DOM onclick bindings
window.swapFromAndTo = swapFromAndTo;
window.clearFromInput = clearFromInput;
window.clearToInput = clearToInput;
window.checkAndResolveRoute = checkAndResolveRoute;
window.trackSelectedRouteBus = trackSelectedRouteBus;
window.loadRouteStopsWithDirection = loadRouteStopsWithDirection;
window.onDestinationChange = onDestinationChange;
window.onBoardingPointChange = onBoardingPointChange;
window.toggleVoiceSearch = toggleVoiceSearch;
window.selectStopFromVoice = selectStopFromVoice;
window.toggleSidebar = toggleSidebar;
window.closeAllModals = closeAllModals;
window.showToast = showToast;
window.openLanguageModal = openLanguageModal;
window.setLanguage = setLanguage;
window.toggleDarkMode = toggleDarkMode;
window.clearRecentSearches = clearRecentSearches;
window.openSettingsModal = openSettingsModal;
window.saveSettings = saveSettings;
window.openShareModal = openShareModal;
window.copyShareLink = copyShareLink;
window.openRateModal = openRateModal;
window.setStarRating = setStarRating;
window.submitRating = submitRating;
window.openReportModal = openReportModal;
window.submitReport = submitReport;
window.openSuggestModal = openSuggestModal;
window.submitSuggestion = submitSuggestion;
window.openAlertsModal = openAlertsModal;
window.openHelpModal = openHelpModal;

// 11. Pay College Fees Modal & Department Email Routing
const PESITM_DEPT_MAIL_MAP = {
    'CSE': { email: 'yhsahana2006@gmail.com', contact: 'CSE Department Accounts' },
    'ECE': { email: 'pesitmac1@pestrust.edu.in', contact: 'Mr. Ravi Kumar' },
    'ISE': { email: 'pesitmac2@pestrust.edu.in', contact: 'Mrs. Manjula' },
    'EEE': { email: 'pesitmac2@pestrust.edu.in', contact: 'Mrs. Manjula' },
    'CV': { email: 'pesitmac2@pestrust.edu.in', contact: 'Mrs. Manjula' },
    'CSE(DS)': { email: 'pesitmac3@pestrust.edu.in', contact: 'Mrs. Shruthi' },
    'CSD': { email: 'pesitmac3@pestrust.edu.in', contact: 'Mrs. Shruthi' },
    'AI&ML': { email: 'pesitmac4@pestrust.edu.in', contact: 'Mrs. Rekha' },
    'CE': { email: 'pesitmac4@pestrust.edu.in', contact: 'Mrs. Rekha' },
    'ME': { email: 'pesitmac4@pestrust.edu.in', contact: 'Mrs. Rekha' },
    'MBA': { email: 'pesitmac5@pestrust.edu.in', contact: 'Ms. Keerthi' },
    'MCA': { email: 'pesitmac5@pestrust.edu.in', contact: 'Ms. Keerthi' }
};

function openPayFeesModal() {
    closeAllModals();
    const m = document.getElementById('payFeesModal');
    if (m) m.classList.add('active');
    updateFeeDeptMailInfo();
}

function updateFeeDeptMailInfo() {
    const dept = document.getElementById('feeDepartment')?.value || '';
    const box = document.getElementById('feeDeptRoutePreview');
    if (!box) return;
    const info = PESITM_DEPT_MAIL_MAP[dept];
    if (!info) {
        box.style.display = 'none';
        box.textContent = '';
        return;
    }
    box.style.display = 'block';
    box.innerHTML = `<i class="fa-solid fa-envelope-circle-check"></i> Will be sent to: <strong>${info.contact}</strong> &mdash; <code>${info.email}</code>`;
}

function onFeeFileSelected(input) {
    const label = document.getElementById('feeSelectedFileName');
    if (!label) return;
    if (input.files && input.files.length > 0) {
        const f = input.files[0];
        const sizeKb = Math.round(f.size / 1024);
        label.textContent = `${f.name} (${sizeKb} KB)`;
        label.classList.remove('text-muted');
        label.style.color = '#166534';
        label.style.fontWeight = '600';
    } else {
        label.textContent = 'No file chosen (PNG, JPG, PDF up to 10MB)';
        label.classList.add('text-muted');
    }
}

function escapeFeeHtml(str) {
    return String(str == null ? '' : str)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;');
}

async function submitPayFeesForm(event) {
    if (event) event.preventDefault();
    const form = document.getElementById('payFeesForm');
    const resultBox = document.getElementById('feeSubmitResult');
    const btn = document.getElementById('btnSubmitPayFees');
    if (!form || !resultBox) return;

    const fileInput = document.getElementById('feeReceiptFile');
    if (!fileInput || !fileInput.files || !fileInput.files.length) {
        resultBox.style.display = 'block';
        resultBox.innerHTML = '<div class="alert alert-danger" style="padding:0.55rem 0.75rem; margin:0;">Please upload your payment screenshot or receipt file before submitting.</div>';
        return;
    }

    const formData = new FormData(form);
    if (btn) btn.disabled = true;
    resultBox.style.display = 'block';
    resultBox.innerHTML = '<div class="alert alert-info" style="padding:0.55rem 0.75rem; margin:0;">Submitting fee receipt to your department Accounts Coordinator...</div>';

    try {
        const resp = await fetch('/student/pay-fees', { method: 'POST', body: formData });
        const data = await resp.json();
        if (!resp.ok || !data.success) {
            resultBox.innerHTML = '';
            const errDiv = document.createElement('div');
            errDiv.className = 'alert alert-danger';
            errDiv.style.cssText = 'padding:0.55rem 0.75rem; margin:0;';
            errDiv.textContent = data.error || 'Submission failed.';
            resultBox.appendChild(errDiv);
            return;
        }

        const gmailBtn = data.gmail_compose_url
            ? `<a href="${escapeFeeHtml(data.gmail_compose_url)}" target="_blank" class="btn btn-sm btn-primary" style="margin-top:0.45rem; margin-right:0.4rem;"><i class="fa-brands fa-google"></i> Send via Gmail Web</a>`
            : '';
        const mailtoBtn = data.mailto_url
            ? `<a href="${escapeFeeHtml(data.mailto_url)}" class="btn btn-sm btn-outline-primary" style="margin-top:0.45rem; margin-right:0.4rem;"><i class="fa-solid fa-envelope"></i> Open Mail App</a>`
            : '';
        const viewBtn = data.receipt_url
            ? `<a href="${escapeFeeHtml(data.receipt_url)}" target="_blank" class="btn btn-sm btn-outline-success" style="margin-top:0.45rem;"><i class="fa-solid fa-file-image"></i> View Uploaded Receipt</a>`
            : '';

        if (data.delivery_status === 'SENT_VIA_SMTP') {
            resultBox.innerHTML = `
                <div class="alert alert-success" style="padding:0.7rem 0.85rem; margin:0; font-size:0.84rem;">
                    <div><strong><i class="fa-solid fa-circle-check"></i> Email Sent Directly to Department!</strong></div>
                    <div style="margin-top:0.25rem;">Coordinator: <strong>${escapeFeeHtml(data.recipient_contact_person)}</strong> (<code>${escapeFeeHtml(data.recipient_email)}</code>)</div>
                    <div style="margin-top:0.15rem;">Subject: <span>${escapeFeeHtml(data.email_subject)}</span></div>
                    <div>${viewBtn}</div>
                </div>
            `;
            showToast(`Email sent directly to ${data.recipient_email}`);
        } else {
            const errNote = data.smtp_error
                ? `<div style="margin-top:0.25rem; color:#991b1b;"><strong>SMTP Error:</strong> ${escapeFeeHtml(data.smtp_error)}</div>`
                : `<div style="margin-top:0.25rem;">Server SMTP credentials are not configured yet (Admin Dashboard &rarr; Fee Receipts &amp; Mail). Click <strong>Send via Gmail Web</strong> below to send your fee email to <code>${escapeFeeHtml(data.recipient_email)}</code> right now:</div>`;
            resultBox.innerHTML = `
                <div class="alert alert-warning" style="padding:0.75rem 0.9rem; margin:0; font-size:0.83rem; background:#fffbeb; border:1px solid #f59e0b; color:#92400e;">
                    <div><strong><i class="fa-solid fa-circle-exclamation"></i> Receipt Saved — Manual Send Needed Until Admin Enables SMTP</strong></div>
                    <div style="margin-top:0.25rem;">Target Mail: <strong>${escapeFeeHtml(data.recipient_contact_person)}</strong> (<code>${escapeFeeHtml(data.recipient_email)}</code>)</div>
                    ${errNote}
                    <div>${gmailBtn}${mailtoBtn}${viewBtn}</div>
                </div>
            `;
            showToast(`Saved! Click Send via Gmail Web to email ${data.recipient_email}`);
        }
    } catch (err) {
        resultBox.innerHTML = '<div class="alert alert-danger" style="padding:0.55rem 0.75rem; margin:0;">Network error submitting fee receipt.</div>';
    } finally {
        if (btn) btn.disabled = false;
    }
}

window.openPayFeesModal = openPayFeesModal;
window.updateFeeDeptMailInfo = updateFeeDeptMailInfo;
window.onFeeFileSelected = onFeeFileSelected;
window.submitPayFeesForm = submitPayFeesForm;
window.toggleMapView = toggleMapView;
window.recenterMap = recenterMap;
window.fitRouteBounds = fitRouteBounds;
window.quickSetAlarmForStop = quickSetAlarmForStop;
window.renderTransitStationTimeline = renderTransitStationTimeline;
window.updateTransitLiveProgress = updateTransitLiveProgress;
window.findNextApproachingStop = findNextApproachingStop;
window.positionMovingBusBadge = positionMovingBusBadge;
window.pollBusLocation = pollBusLocation;

// Initialize theme on load
document.addEventListener('DOMContentLoaded', () => {
    const savedTheme = localStorage.getItem('transitx_theme');
    if (savedTheme === 'dark') {
        document.body.classList.add('dark-theme');
        updateThemeBadge(true);
    }
    const savedLang = localStorage.getItem('transitx_language');
    if (savedLang) {
        setLanguage(savedLang);
    }
});

/**
 * Automatic Route and Direction Resolution Logic
 * Matches any of the 5 routes in both Forward and Reverse directions
 */
function isRouteStopMatch(stopName, queryLower) {
    if (!stopName || !queryLower) return false;
    const sn = stopName.trim().toLowerCase();
    return sn === queryLower || sn.includes(queryLower) || (sn.length >= 4 && queryLower.includes(sn));
}

function checkAndResolveRoute() {
    const confirmBox = document.getElementById('routeConfirmationBox');
    const confirmSubtitle = document.getElementById('routeConfirmSubtitle');
    const directionBadge = document.getElementById('routeDirectionBadge');
    const btnTrack = document.getElementById('btnTrackBus');

    const boardingSelect = document.getElementById('boardingPointSelect');
    const destSelect = document.getElementById('destinationSelect');

    const fromVal = (boardingSelect && boardingSelect.value) ? boardingSelect.value.trim() : (selectedBoardingPoint || '').trim();
    const toVal = (destSelect && destSelect.value) ? destSelect.value.trim() : (selectedDestination || '').trim();

    selectedBoardingPoint = fromVal;
    selectedDestination = toVal;
    window.selectedBoardingPoint = fromVal;
    window.selectedDestination = toVal;

    if (!fromVal || !toVal || fromVal === toVal) {
        if (confirmBox) confirmBox.style.display = 'none';
        if (btnTrack) btnTrack.disabled = true;
        currentResolvedRoute = null;
        window.currentResolvedRoute = null;
        return;
    }

    const fromLower = fromVal.toLowerCase();
    const toLower = toVal.toLowerCase();
    const busSelect = document.getElementById('busSelect');

    // Collect active trip map (routeId -> busOption)
    const activeBusByRouteId = {};
    if (busSelect) {
        for (let i = 0; i < busSelect.options.length; i++) {
            const opt = busSelect.options[i];
            if (opt.getAttribute('data-active') === 'true') {
                const rid = parseInt(opt.getAttribute('data-route-id'));
                if (!isNaN(rid)) activeBusByRouteId[rid] = opt;
            }
        }
    }

    let bestRoute = null;
    let bestScore = -1;
    let bestDirection = (fromLower.includes('campus') || fromLower.includes('pesit')) ? 'reverse' : 'forward';

    if (window.ALL_ROUTES && window.ALL_ROUTES.length > 0) {
        for (const rt of window.ALL_ROUTES) {
            const rStart = (rt.startingPoint || rt.source || '').trim().toLowerCase();
            const rDest = (rt.destination || '').trim().toLowerCase();
            const stops = rt.stops || [];

            const idxFrom = stops.findIndex(st => isRouteStopMatch(st.stopName, fromLower));
            const idxTo = stops.findIndex(st => isRouteStopMatch(st.stopName, toLower));
            const exactStartFwd = rStart && (fromLower.includes(rStart) || rStart.includes(fromLower));
            const exactDestFwd = rDest && (toLower.includes(rDest) || rDest.includes(toLower));
            const exactStartRev = rDest && (fromLower.includes(rDest) || rDest.includes(fromLower));
            const exactDestRev = rStart && (toLower.includes(rStart) || rStart.includes(toLower));

            const matchesAny = (idxFrom >= 0) || (idxTo >= 0) || exactStartFwd || exactDestFwd || exactStartRev || exactDestRev;
            if (!matchesAny) continue;

            let score = 0;
            if (idxFrom >= 0 && idxTo >= 0 && idxFrom !== idxTo) score += 1500;
            else if (exactStartFwd && exactDestFwd) score += 1200;
            else if (exactStartRev && exactDestRev) score += 1150;
            else if (idxFrom >= 0 || idxTo >= 0) score += 200;
            if (activeBusByRouteId[rt.id]) score += 400;
            if (rt.assignedDriverId && rt.assignedBusId) score += 50;
            if (rt.id === currentRouteId) score += 15;

            if (score > bestScore) {
                bestScore = score;
                bestRoute = rt;
                if (idxFrom >= 0 && idxTo >= 0 && idxFrom !== idxTo) {
                    bestDirection = idxFrom > idxTo ? 'reverse' : 'forward';
                } else if (exactStartFwd && exactDestFwd) {
                    bestDirection = 'forward';
                } else if (exactStartRev && exactDestRev) {
                    bestDirection = 'reverse';
                } else {
                    bestDirection = (fromLower.includes('campus') || fromLower.includes('pesit')) ? 'reverse' : 'forward';
                }
            }
        }
    }

    // If custom typed location wasn't matched by name, match by saved coordinates to closest route stop
    if (!bestRoute && Array.isArray(window.ALL_CATALOG_STOPS) && Array.isArray(window.ALL_ROUTES)) {
        const lookupCoords = (nameLower) => window.ALL_CATALOG_STOPS.find(s => (s.stopName || '').toLowerCase() === nameLower && s.latitude != null && s.longitude != null);
        const targetStop = lookupCoords(fromLower) || lookupCoords(toLower);
        if (targetStop) {
            let minKm = 15.0;
            window.ALL_ROUTES.forEach(rt => {
                (rt.stops || []).forEach(st => {
                    if (st.latitude == null || st.longitude == null) return;
                    const d = calculateHaversine(targetStop.latitude, targetStop.longitude, parseFloat(st.latitude), parseFloat(st.longitude));
                    if (d < minKm) {
                        minKm = d;
                        bestRoute = rt;
                    }
                });
            });
        }
    }

    let routeId = bestRoute ? bestRoute.id : null;
    let direction = bestDirection;

    if (!routeId) {
        const keyTarget = (direction === 'reverse') ? toLower : fromLower;
        if (keyTarget.includes('siddharudha') || keyTarget.includes('kanchibag') || keyTarget.includes('hosmane') || keyTarget.includes('rangappa') || keyTarget.includes('madhavchari') || keyTarget.includes('halappa') || keyTarget.includes('kadada') || keyTarget.includes('bilki') || keyTarget.includes('jd katte') || keyTarget.includes('machenhalli') || keyTarget.includes('old town') || keyTarget.includes('malavagoppa') || keyTarget.includes('harige') || keyTarget.includes('sugar factory')) routeId = 10;
        else if (keyTarget.includes('tiptur') || keyTarget.includes('manchen') || keyTarget.includes('arsikere') || keyTarget.includes('kadur') || keyTarget.includes('birur') || keyTarget.includes('tarikere')) routeId = 6;
        else if (keyTarget.includes('bhadra')) routeId = 5;
        else if (keyTarget.includes('arena') || keyTarget.includes('koppa')) routeId = 4;
        else if (keyTarget.includes('vidya')) routeId = 3;
        else if (keyTarget.includes('railway') || keyTarget.includes('station') || keyTarget.includes('train')) routeId = 2;
        else routeId = 1;
    }

    const dbRoute = (window.ALL_ROUTES && window.ALL_ROUTES.length > 0) ? window.ALL_ROUTES.find(r => r.id === routeId) : null;
    const routeInfo = (dbRoute ? {
        id: dbRoute.id,
        name: dbRoute.routeName,
        shortName: dbRoute.routeName,
        source: dbRoute.startingPoint || dbRoute.source,
        destination: dbRoute.destination,
        defaultBusId: dbRoute.assignedBusId || dbRoute.id
    } : null) || ROUTE_DIRECTORY[routeId] || ROUTE_DIRECTORY[1];

    let targetBusId = activeBusByRouteId[routeId] ? parseInt(activeBusByRouteId[routeId].value) : null;
    if (!targetBusId) {
        targetBusId = (dbRoute && dbRoute.assignedBusId) ? dbRoute.assignedBusId : routeInfo.defaultBusId;
    }

    const routeSel = document.getElementById('routeDropdownSelect');
    if (routeSel && routeSel.value !== String(routeId)) {
        routeSel.value = String(routeId);
    }

    currentResolvedRoute = {
        routeId: routeId,
        direction: direction,
        routeName: routeInfo.name,
        shortName: routeInfo.shortName,
        busId: targetBusId,
        source: fromVal,
        destination: toVal
    };
    window.currentResolvedRoute = currentResolvedRoute;

    // Show Green Confirmation Message
    if (confirmBox) confirmBox.style.display = 'flex';
    if (confirmSubtitle) {
        confirmSubtitle.innerText = `${routeInfo.name}: ${fromVal} ➔ ${toVal}`;
    }
    if (directionBadge) {
        if (direction === 'forward') {
            directionBadge.innerHTML = `<i class="fa-solid fa-arrow-right-long"></i> Towards ${toVal}`;
            directionBadge.style.background = '#ecfdf5';
            directionBadge.style.color = '#047857';
            directionBadge.style.borderColor = '#a7f3d0';
        } else {
            directionBadge.innerHTML = `<i class="fa-solid fa-arrow-left-long"></i> Towards ${toVal} (Return Journey)`;
            directionBadge.style.background = '#fef3c7';
            directionBadge.style.color = '#92400e';
            directionBadge.style.borderColor = '#fde68a';
        }
    }

    // Enable Track Bus Button
    if (btnTrack) {
        btnTrack.disabled = false;
    }
}

/**
 * Track Bus action triggered on clicking "Track Bus"
 */
async function trackSelectedRouteBus() {
    console.log('[TRANSITX] trackSelectedRouteBus triggered in student_map.js');
    const btn = document.getElementById('btnTrackBus');
    const origHtml = '<i class="fa-solid fa-bus"></i> FIND BUSES / TRACK BUS';

    const boardingSelect = document.getElementById('boardingPointSelect');
    const destSelect = document.getElementById('destinationSelect');
    const fromVal = (boardingSelect && boardingSelect.value) ? boardingSelect.value.trim() : (selectedBoardingPoint || '').trim();
    const toVal = (destSelect && destSelect.value) ? destSelect.value.trim() : (selectedDestination || '').trim();

    if (!fromVal || !toVal || fromVal === toVal) {
        showToast('Please select different Origin and Destination stations');
        return;
    }

    if (btn) {
        btn.innerHTML = '<i class="fa-solid fa-spinner fa-spin"></i> FINDING BUSES...';
        btn.disabled = true;
    }

    try {
        closeAllStopComboboxes();
        userManuallySelectedRoute = true;
        await refreshLiveBusDirectory();
        // Always re-resolve route fresh from selected values
        checkAndResolveRoute();

        if (!currentResolvedRoute) {
            return;
        }

        const { routeId, direction, busId, routeName } = currentResolvedRoute;
        currentDirection = direction;
        currentBusId = busId;
        currentRouteId = routeId;

        // Sync underlying busSelect element
        const busSelect = document.getElementById('busSelect');
        if (busSelect) {
            busSelect.value = String(busId);
            try { updateBusDetailsFromDropdown(); } catch (e) {}
        }

        selectedTargetStopId = null;

        if (pollingInterval) {
            clearInterval(pollingInterval);
            pollingInterval = null;
        }

        // Clear previous map layers
        try { clearRouteAndStops(); } catch (e) {}

        // Load and render stops in the selected direction
        await loadRouteStopsWithDirection(routeId, busId, direction);

        // Scroll to tracking timeline section smoothly
        const timelineCard = document.getElementById('timelineViewCard') || document.querySelector('.tracking-grid');
        if (timelineCard) {
            timelineCard.scrollIntoView({ behavior: 'smooth', block: 'start' });
        }

        showToast(`Tracking live route: ${fromVal} ➔ ${toVal}`);

        // Poll live GPS telemetry every 2 seconds
        try {
            pollBusLocation(true);
            pollingInterval = setInterval(() => {
                pollBusLocation(false);
            }, 2000);
        } catch (e) {}
    } catch (err) {
        console.error('[TRANSITX] trackSelectedRouteBus error:', err);
    } finally {
        setTimeout(() => {
            if (btn) {
                btn.innerHTML = origHtml;
                btn.disabled = false;
            }
        }, 500);
    }
}

/**
 * Fetch and render stops supporting both Forward and Reverse travel directions
 */
async function loadRouteStopsWithDirection(routeId, busId, direction) {
    let stops = null;
    try {
        const response = await fetch(`/api/routes/${routeId}/stops`);
        const data = await response.json();
        if (data && data.success && data.stops && data.stops.length > 0) {
            stops = data.stops;
        }
    } catch (netErr) {
        console.warn('[Network fetch failed, using fallback stops]:', netErr);
    }

    // If API response is empty or network failed, use embedded route stop directory
    if (!stops || stops.length === 0) {
        if (FALLBACK_ROUTE_STOPS && FALLBACK_ROUTE_STOPS[routeId]) {
            stops = JSON.parse(JSON.stringify(FALLBACK_ROUTE_STOPS[routeId]));
        }
    }

    if (stops && stops.length > 0) {
        let orderedStops = [...stops];

        // If reverse direction, reverse the stops list so PESITM Campus is first and Destination is last
        if (direction === 'reverse') {
            orderedStops = orderedStops.reverse();
            orderedStops.forEach((s, idx) => {
                s.displayOrder = idx + 1;
            });
        } else {
            orderedStops.forEach((s, idx) => {
                s.displayOrder = s.stopOrder != null ? s.stopOrder : (idx + 1);
            });
        }

        currentRouteStops = orderedStops;
        window.currentRouteStops = orderedStops;

        const fromName = selectedBoardingPoint || (direction === 'reverse' ? 'PESITM Campus' : (ROUTE_DIRECTORY[routeId] ? ROUTE_DIRECTORY[routeId].source : 'From'));
        const toName = selectedDestination || (direction === 'reverse' ? (ROUTE_DIRECTORY[routeId] ? ROUTE_DIRECTORY[routeId].source : 'To') : 'PESITM Campus');
        const displayTitle = `Route ${routeId}: ${fromName} ➔ ${toName}`;

        // Render timeline and UI elements FIRST so they never fail
        renderTransitStationTimeline(orderedStops, displayTitle);
        renderRouteStopsTimeline(orderedStops);
        populateStopDropdown(orderedStops);
        populateAlarmStopDropdown(orderedStops);

        // Ensure the live moving bus badge is visible on the station timeline track immediately
        const movingBadge = document.getElementById('movingBusBadge');
        if (movingBadge && orderedStops.length > 0) {
            movingBadge.style.display = 'flex';
            setTimeout(() => {
                const firstRow = document.getElementById(`timelineRow-${orderedStops[0].id}`);
                if (firstRow && movingBadge) {
                    movingBadge.style.top = `${firstRow.offsetTop + 18}px`;
                }
            }, 60);
        }

        // Render map elements safely
        renderAllRoutesOverviewOnStudentMap();
        renderRouteStops(orderedStops);
        renderRoutePolyline(orderedStops);
    } else {
        await fetchBusStops(busId);
    }
}

/**
 * Initialize Leaflet OpenStreetMap + All Routes Overview Layer
 */
let showAllRoutesOverview = true;
let overviewRouteLayers = [];

function renderAllRoutesOverviewOnStudentMap() {
    if (!map || typeof L === 'undefined') return;
    overviewRouteLayers.forEach(l => {
        try { map.removeLayer(l); } catch (e) {}
    });
    overviewRouteLayers = [];

    if (!showAllRoutesOverview) return;
    const routes = window.ALL_ROUTES || [];
    const colors = ['#0d9488', '#7c3aed', '#d97706', '#0284c7', '#be185d', '#4f46e5', '#059669'];

    routes.forEach((rt, idx) => {
        if (!rt || rt.id === currentRouteId) return; // Active route is drawn prominently by renderRoutePolyline/Stops
        const stops = rt.stops || [];
        if (stops.length === 0) return;

        const color = colors[idx % colors.length];
        const pts = stops
            .filter(s => s.latitude != null && s.longitude != null)
            .map(s => [parseFloat(s.latitude), parseFloat(s.longitude)]);

        if (pts.length >= 2) {
            const poly = L.polyline(pts, {
                color: color,
                weight: 3,
                opacity: 0.45,
                lineJoin: 'round'
            }).addTo(map);
            poly.bindTooltip(`<strong>${escapeHtml(rt.routeName)}</strong> (${stops.length} stops) — Click to switch`);
            poly.on('click', () => {
                const routeSelect = document.getElementById('routeDropdownSelect');
                if (routeSelect) routeSelect.value = String(rt.id);
                onStudentRouteSelect(rt.id);
            });
            overviewRouteLayers.push(poly);
        }

        stops.forEach((st, sIdx) => {
            const lat = parseFloat(st.latitude), lon = parseFloat(st.longitude);
            if (isNaN(lat) || isNaN(lon)) return;
            const dot = L.circleMarker([lat, lon], {
                radius: 4,
                color: color,
                fillColor: '#ffffff',
                fillOpacity: 0.9,
                weight: 2
            }).addTo(map);
            dot.bindTooltip(`${escapeHtml(rt.routeName)} • #${st.stopOrder || (sIdx + 1)} ${escapeHtml(st.stopName)}`);
            dot.on('click', () => {
                const routeSelect = document.getElementById('routeDropdownSelect');
                if (routeSelect) routeSelect.value = String(rt.id);
                onStudentRouteSelect(rt.id);
            });
            overviewRouteLayers.push(dot);
        });
    });
}
window.renderAllRoutesOverviewOnStudentMap = renderAllRoutesOverviewOnStudentMap;

function toggleAllRoutesOnStudentMap() {
    showAllRoutesOverview = !showAllRoutesOverview;
    const lbl = document.getElementById('lblAllRoutesMap');
    if (lbl) lbl.innerText = showAllRoutesOverview ? 'All Routes: ON' : 'All Routes: OFF';
    renderAllRoutesOverviewOnStudentMap();
    if (showAllRoutesOverview) {
        showToast('Showing all college routes and stops on map');
    } else {
        showToast('Showing active route only');
    }
}
window.toggleAllRoutesOnStudentMap = toggleAllRoutesOnStudentMap;

function createPastelLeafletTileLayer(targetMap, typeName = null) {
    const type = typeName || currentTransitMapType || (window.getSavedTransitMapType ? window.getSavedTransitMapType() : 'default');
    if (typeof window.createTransitLeafletTileLayer === 'function') {
        return window.createTransitLeafletTileLayer(type).addTo(targetMap);
    }
    return L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
        maxZoom: 19,
        attribution: '© OpenStreetMap contributors'
    }).addTo(targetMap);
}
window.createPastelLeafletTileLayer = createPastelLeafletTileLayer;

function applyTransitMapTypeClasses(typeName) {
    const norm = window.normalizeTransitMapType ? window.normalizeTransitMapType(typeName) : ((typeName === 'satellite' || typeName === 'terrain') ? typeName : 'default');
    const ids = ['studentInteractiveMap', 'busMap', 'mapFullscreenOverlay'];
    ids.forEach(id => {
        const el = document.getElementById(id);
        if (!el) return;
        el.classList.remove('tx-map-type-default', 'tx-map-type-satellite', 'tx-map-type-terrain');
        el.classList.add(`tx-map-type-${norm}`);
        el.setAttribute('data-map-type', norm);
    });
}

function updateMapTypeSelectorButtons(typeName) {
    const norm = window.normalizeTransitMapType ? window.normalizeTransitMapType(typeName) : ((typeName === 'satellite' || typeName === 'terrain') ? typeName : 'default');
    document.querySelectorAll('.tx-map-type-tile[data-map-type]').forEach(btn => {
        const isSel = btn.getAttribute('data-map-type') === norm;
        btn.classList.toggle('is-selected', isSel);
        btn.setAttribute('aria-pressed', isSel ? 'true' : 'false');
    });
}

function syncModalRouteOutlines() {
    if (!map || typeof L === 'undefined') return;
    if (routeOutlinePolyline) {
        map.removeLayer(routeOutlinePolyline);
        routeOutlinePolyline = null;
    }
    if (nextStopOutlinePolyline) {
        map.removeLayer(nextStopOutlinePolyline);
        nextStopOutlinePolyline = null;
    }
    if (currentTransitMapType !== 'satellite') return;

    if (Array.isArray(lastRoutePolyCoords) && lastRoutePolyCoords.length >= 2) {
        routeOutlinePolyline = L.polyline(lastRoutePolyCoords, {
            color: '#ffffff',
            weight: 8.5,
            opacity: 0.95,
            lineCap: 'round',
            lineJoin: 'round'
        }).addTo(map);
        if (routePolyline && typeof routePolyline.bringToFront === 'function') {
            routePolyline.bringToFront();
        }
    }
    if (Array.isArray(lastNextStopSegCoords) && lastNextStopSegCoords.length >= 2) {
        nextStopOutlinePolyline = L.polyline(lastNextStopSegCoords, {
            color: '#ffffff',
            weight: 8,
            opacity: 0.92,
            lineCap: 'round',
            lineJoin: 'round'
        }).addTo(map);
        if (nextStopSegmentPolyline && typeof nextStopSegmentPolyline.bringToFront === 'function') {
            nextStopSegmentPolyline.bringToFront();
        }
    }
}

function setTransitMapType(typeName) {
    const norm = window.normalizeTransitMapType ? window.normalizeTransitMapType(typeName) : ((typeName === 'satellite' || typeName === 'terrain') ? typeName : 'default');
    currentTransitMapType = norm;
    if (typeof window.saveTransitMapType === 'function') {
        window.saveTransitMapType(norm);
    } else {
        try {
            if (window.localStorage) window.localStorage.setItem('transitx_student_map_type', norm);
        } catch (e) {}
    }

    updateMapTypeSelectorButtons(norm);
    applyTransitMapTypeClasses(norm);

    if (map && typeof L !== 'undefined') {
        if (modalBaseTileLayer && map.hasLayer(modalBaseTileLayer)) {
            map.removeLayer(modalBaseTileLayer);
        }
        if (norm === 'satellite' && map.getZoom() > 18) {
            map.setZoom(18);
        }
        modalBaseTileLayer = createPastelLeafletTileLayer(map, norm);
        if (modalBaseTileLayer && typeof modalBaseTileLayer.bringToBack === 'function') {
            modalBaseTileLayer.bringToBack();
        }
        syncModalRouteOutlines();
    }

    if (window.StudentMapEngine && typeof window.StudentMapEngine.setMapType === 'function') {
        window.StudentMapEngine.setMapType(norm);
    }
}
window.setTransitMapType = setTransitMapType;

function initMapTypeSelectorUi() {
    currentTransitMapType = typeof window.getSavedTransitMapType === 'function' ? window.getSavedTransitMapType() : 'default';
    updateMapTypeSelectorButtons(currentTransitMapType);
    applyTransitMapTypeClasses(currentTransitMapType);

    document.querySelectorAll('.tx-map-type-grid').forEach(grid => {
        if (grid.__txKeyBound) return;
        grid.__txKeyBound = true;
        grid.addEventListener('keydown', (evt) => {
            const tiles = Array.from(grid.querySelectorAll('.tx-map-type-tile[data-map-type]'));
            if (!tiles.length) return;
            const curIdx = tiles.indexOf(document.activeElement);
            if (curIdx < 0) return;
            let nextIdx = -1;
            if (evt.key === 'ArrowRight' || evt.key === 'ArrowDown') {
                nextIdx = (curIdx + 1) % tiles.length;
            } else if (evt.key === 'ArrowLeft' || evt.key === 'ArrowUp') {
                nextIdx = (curIdx - 1 + tiles.length) % tiles.length;
            } else if (evt.key === 'Home') {
                nextIdx = 0;
            } else if (evt.key === 'End') {
                nextIdx = tiles.length - 1;
            }
            if (nextIdx >= 0) {
                evt.preventDefault();
                tiles[nextIdx].focus();
                const t = tiles[nextIdx].getAttribute('data-map-type');
                if (t) setTransitMapType(t);
            }
        });
    });
}

function zoomModalBusMapIn() {
    if (map && typeof map.zoomIn === 'function') map.zoomIn();
}
function zoomModalBusMapOut() {
    if (map && typeof map.zoomOut === 'function') map.zoomOut();
}
window.zoomModalBusMapIn = zoomModalBusMapIn;
window.zoomModalBusMapOut = zoomModalBusMapOut;

function formatStudentDateTime(ms) {
    if (!ms || !Number.isFinite(Number(ms))) return '--';
    try {
        const d = new Date(Number(ms));
        const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
        let h = d.getHours();
        const m = String(d.getMinutes()).padStart(2, '0');
        const ampm = h >= 12 ? 'PM' : 'AM';
        h = h % 12 || 12;
        return `${d.getDate()} ${months[d.getMonth()]} ${d.getFullYear()}, ${h}:${m} ${ampm}`;
    } catch (e) {
        return '--';
    }
}

function syncReferenceDashboardCards({
    busName = null,
    headerSubtitle = null,
    nextStopName = null,
    nextStopEta = null,
    busStatusText = null,
    busStatusState = null,
    routeName = null,
    lastUpdatedMs = null
} = {}) {
    const hBus = document.getElementById('txHeaderBusName');
    const hSub = document.getElementById('txHeaderSubtitle');
    const nsName = document.getElementById('txCardNextStopName');
    const nsEta = document.getElementById('txCardNextStopEta');
    const bStatus = document.getElementById('txBottomBusStatus');
    const bRoute = document.getElementById('txBottomRoute');
    const bUpdated = document.getElementById('txBottomLastUpdated');
    const bInterval = document.getElementById('txBottomUpdateInterval');

    if (hBus && busName !== null) hBus.innerText = busName || '--';
    if (hSub && headerSubtitle !== null) hSub.innerText = headerSubtitle || 'Waiting for GPS';
    if (nsName && nextStopName !== null) nsName.innerText = nextStopName || '--';
    if (nsEta && nextStopEta !== null) nsEta.innerText = nextStopEta || '--';
    if (bStatus && busStatusText !== null) {
        bStatus.innerText = busStatusText || 'Waiting for GPS';
        bStatus.className = 'tx-status-cell-val';
        if (busStatusState === 'live') bStatus.classList.add('tx-status-val-live');
        else if (busStatusState === 'weak') bStatus.classList.add('tx-status-val-weak');
        else if (busStatusState === 'offline') bStatus.classList.add('tx-status-val-offline');
    }
    if (bRoute && routeName !== null) bRoute.innerText = routeName || '--';
    if (bUpdated && lastUpdatedMs !== null) {
        bUpdated.innerText = lastUpdatedMs > 0 ? formatStudentDateTime(lastUpdatedMs) : '--';
    }
    if (bInterval) bInterval.innerText = '2 Seconds';
}

function renderRightProgressTimeline(stops, stateByIdx = null) {
    const listEl = document.getElementById('txRouteProgressList');
    if (!listEl) return;
    if (!Array.isArray(stops) || stops.length === 0) {
        listEl.innerHTML = '<div class="small text-muted py-2">Waiting for GPS / active bus route...</div>';
        return;
    }

    listEl.innerHTML = stops.map((stop, idx) => {
        const st = stateByIdx && stateByIdx[idx] ? stateByIdx[idx] : 'upcoming';
        const rowCls = st === 'passed' ? 'is-passed' : (st === 'current' ? 'is-current' : 'is-upcoming');
        const iconHtml = st === 'passed'
            ? '<i class="fa-solid fa-check"></i>'
            : (st === 'current' ? '<i class="fa-solid fa-bus"></i>' : '');
        const pillCls = st === 'passed' ? 'tx-rp-pill-passed' : (st === 'current' ? 'tx-rp-pill-current' : 'tx-rp-pill-upcoming');
        const pillTxt = st === 'passed' ? 'Passed' : (st === 'current' ? 'Current' : 'Upcoming');
        const name = stop.stopName || stop.stop_name || 'Bus Stop';
        return `
            <div class="tx-rp-row ${rowCls}" onclick="selectStopForEta(${stop.id})" title="${escapeHtml(name)}">
                <div class="tx-rp-left">
                    <span class="tx-rp-node">${iconHtml}</span>
                    <span class="tx-rp-name">${escapeHtml(name)}</span>
                </div>
                <span class="tx-rp-pill ${pillCls}">${pillTxt}</span>
            </div>
        `;
    }).join('');
}

function drawNextStopSegmentOnModal(coordsLatLon) {
    lastNextStopSegCoords = Array.isArray(coordsLatLon) && coordsLatLon.length >= 2 ? coordsLatLon : null;
    if (nextStopOutlinePolyline && map) {
        map.removeLayer(nextStopOutlinePolyline);
        nextStopOutlinePolyline = null;
    }
    if (nextStopSegmentPolyline && map) {
        map.removeLayer(nextStopSegmentPolyline);
        nextStopSegmentPolyline = null;
    }
    if (map && typeof L !== 'undefined' && Array.isArray(coordsLatLon) && coordsLatLon.length >= 2) {
        if (currentTransitMapType === 'satellite') {
            nextStopOutlinePolyline = L.polyline(coordsLatLon, {
                color: '#ffffff',
                weight: 8,
                opacity: 0.92,
                lineCap: 'round',
                lineJoin: 'round'
            }).addTo(map);
        }
        nextStopSegmentPolyline = L.polyline(coordsLatLon, {
            color: '#f97316',
            weight: 4.5,
            opacity: 0.95,
            dashArray: '8, 7',
            lineCap: 'round',
            lineJoin: 'round'
        }).addTo(map);
        if (nextStopSegmentPolyline.bringToFront) nextStopSegmentPolyline.bringToFront();
    }
    if (window.StudentMapEngine && typeof window.StudentMapEngine.setNextStopRoadSegment === 'function') {
        window.StudentMapEngine.setNextStopRoadSegment(coordsLatLon);
    }
}

function updateNextStopRoadSegment(busLat, busLon, nextStop) {
    if (!nextStop || nextStop.latitude == null || nextStop.longitude == null) {
        drawNextStopSegmentOnModal(null);
        lastNextSegKey = null;
        return;
    }
    const stopLat = parseFloat(nextStop.latitude);
    const stopLon = parseFloat(nextStop.longitude);
    if (!Number.isFinite(stopLat) || !Number.isFinite(stopLon)) return;

    const bucketKey = `${nextStop.id}:${busLat.toFixed(3)},${busLon.toFixed(3)}`;
    if (bucketKey === lastNextSegKey && (nextStopSegmentPolyline || !map)) {
        return;
    }
    lastNextSegKey = bucketKey;

    if (!nextStopSegmentPolyline) {
        drawNextStopSegmentOnModal([[busLat, busLon], [stopLat, stopLon]]);
    }

    if (nextSegFetchInFlight) return;
    nextSegFetchInFlight = true;
    fetch(`/api/student/directions?origin_lat=${encodeURIComponent(busLat)}&origin_lon=${encodeURIComponent(busLon)}&dest_lat=${encodeURIComponent(stopLat)}&dest_lon=${encodeURIComponent(stopLon)}`, { cache: 'no-store' })
        .then(r => r.ok ? r.json() : null)
        .then(d => {
            if (d && d.success && Array.isArray(d.route_geometry) && d.route_geometry.length >= 2) {
                const coords = d.route_geometry
                    .filter(pt => Array.isArray(pt) && pt.length >= 2)
                    .map(pt => [Number(pt[0]), Number(pt[1])]);
                if (coords.length >= 2) {
                    drawNextStopSegmentOnModal(coords);
                }
            }
        })
        .catch(() => {})
        .finally(() => {
            nextSegFetchInFlight = false;
        });
}

function initLeafletMap() {
    if (typeof L === 'undefined' || !document.getElementById('busMap')) {
        console.warn('[TRANSITX] Leaflet library or busMap container not ready');
        return;
    }
    if (map) {
        window.map = map;
        return;
    }
    try {
        map = L.map('busMap', {
            zoomControl: false,
            attributionControl: true
        }).setView(PESIT_DEFAULT_COORDS, DEFAULT_ZOOM);

        window.map = map;
        currentTransitMapType = typeof window.getSavedTransitMapType === 'function' ? window.getSavedTransitMapType() : 'default';
        applyTransitMapTypeClasses(currentTransitMapType);

        // Base map layer matching current Map Type selection (Default | Satellite | Terrain)
        modalBaseTileLayer = createPastelLeafletTileLayer(map, currentTransitMapType);

        // Render all routes overview layer
        renderAllRoutesOverviewOnStudentMap();
        // Do not place busMarker at hardcoded PESIT_DEFAULT_COORDS; wait for live driver GPS
        map.on('dragstart', () => {
            if (isFollowingBusModal) {
                setModalFollowBus(false);
            }
        });
    } catch (e) {
        console.warn('[TRANSITX] Leaflet map init error:', e);
    }
}
window.initLeafletMap = initLeafletMap;

/**
 * Create styled Live Bus Marker (blue circle, white bus icon, pulsing halo, top pill label)
 */
function createBusMarker(latLng) {
    const busIconHtml = `
        <div class="tx-live-bus-wrap" id="busMarkerBubble">
            <div class="tx-bus-live-label" id="busLiveLabelPill">
                <span class="tx-bus-live-dot" id="busLiveLabelDot"></span>
                <span>Bus Live Location</span>
            </div>
            <div class="tx-bus-halo"></div>
            <span id="busHeadingIndicator" style="display:none; position:absolute; inset:-6px; pointer-events:none; transition: transform 0.25s linear;">
                <span style="position:absolute; top:-7px; left:50%; transform:translateX(-50%); width:0; height:0; border-left:6px solid transparent; border-right:6px solid transparent; border-bottom:10px solid #0f2d6b; filter:drop-shadow(0 1px 1px rgba(0,0,0,0.35));"></span>
            </span>
            <div class="tx-bus-circle">
                <i class="fa-solid fa-bus"></i>
            </div>
        </div>
    `;

    const customIcon = L.divIcon({
        className: 'custom-bus-div-icon',
        html: busIconHtml,
        iconSize: [44, 44],
        iconAnchor: [22, 22],
        popupAnchor: [0, -24]
    });

    busMarker = L.marker(latLng, { icon: customIcon, zIndexOffset: 1000 }).addTo(map);
    busMarkerCurrentLatLng = Array.isArray(latLng) ? [Number(latLng[0]), Number(latLng[1])] : null;
    busMarker.bindPopup('<div class="train-style-popup"><div class="popup-bus-title">College Bus</div><div class="popup-bus-dist">Loading live telemetry...</div></div>');
}

/**
 * Resolve route & display metadata strictly for a specific bus ID (never borrowing from another bus)
 */
function resolveBusRouteMetadata(busId) {
    const numBusId = Number(busId);
    const busSelect = document.getElementById('busSelect');
    let selOpt = null;
    if (busSelect && Number.isFinite(numBusId)) {
        if (busSelect.selectedIndex >= 0 && busSelect.options[busSelect.selectedIndex]
                && Number(busSelect.options[busSelect.selectedIndex].value) === numBusId) {
            selOpt = busSelect.options[busSelect.selectedIndex];
        } else {
            for (let i = 0; i < busSelect.options.length; i++) {
                if (Number(busSelect.options[i].value) === numBusId) {
                    selOpt = busSelect.options[i];
                    break;
                }
            }
        }
    }

    const busMeta = Array.isArray(window.ALL_BUSES)
        ? window.ALL_BUSES.find(b => Number(b.id) === numBusId)
        : null;

    const rawOptRoute = selOpt ? parseInt(selOpt.getAttribute('data-route-id')) : NaN;
    let routeId = null;
    if (busMeta && busMeta.activeTripId != null && busMeta.activeRouteId != null) {
        routeId = Number(busMeta.activeRouteId);
    } else if (!isNaN(rawOptRoute)) {
        routeId = rawOptRoute;
    } else if (busMeta && busMeta.assignedRouteId != null) {
        routeId = Number(busMeta.assignedRouteId);
    }

    return { selOpt, busMeta, routeId };
}

/**
 * Handle bus dropdown change
 */
function onBusChange(busId) {
    if (!busId) return;

    const timelineCard = document.getElementById('timelineViewCard');
    if (timelineCard) timelineCard.style.display = 'block';

    userManuallySelectedRoute = true;
    currentBusId = parseInt(busId);
    selectedTargetStopId = null;
    userSelectedTargetStop = false;

    const busSelect = document.getElementById('busSelect');
    if (busSelect && String(busSelect.value) !== String(currentBusId)) {
        busSelect.value = String(currentBusId);
    }

    const { routeId } = resolveBusRouteMetadata(currentBusId);
    currentRouteId = (routeId != null && Number.isFinite(routeId)) ? routeId : null;

    const routeDropdown = document.getElementById('routeDropdownSelect');
    if (routeDropdown) {
        routeDropdown.value = currentRouteId != null ? String(currentRouteId) : '';
    }

    currentRouteStops = [];
    window.currentRouteStops = [];
    lastKnownLocation = null;
    window.lastKnownLocation = null;
    lastKnownLocationTimestampMs = 0;
    lastAppliedBusTripKey = null;
    lastAppliedUpdatedAtMs = 0;
    busMarkerCurrentLatLng = null;
    cancelModalBusAnimation();
    setModalFollowBus(true);
    lastAutoEtaFetchMs = 0;
    lastAutoEtaStopId = null;
    lastActiveNextInfo = null;
    routeProgressState = {
        routeId: currentRouteId, busId: currentBusId, direction: currentDirection,
        arrivedStopIds: new Set(), departedStopIds: new Set(), maxConfirmedPassedIdx: -1
    };

    // Reset UI indicators cleanly without retaining any prior bus location/ETA
    updateBusDetailsFromDropdown();
    clearRouteAndStops();
    renderEmptyStops();
    renderAllRoutesOverviewOnStudentMap();

    const etaMinEl = document.getElementById('dispEtaMinutes');
    const etaDistEl = document.getElementById('dispEtaDistance');
    const locElem = document.getElementById('dispBusLocation');
    const movingBadge = document.getElementById('movingBusBadge');
    const trackProgress = document.getElementById('transitTrackProgress');
    if (etaMinEl) etaMinEl.innerText = '--';
    if (etaDistEl) etaDistEl.innerText = '--';
    if (locElem) {
        locElem.dataset.waiting = 'true';
        locElem.innerText = 'Checking bus location...';
    }
    if (movingBadge) movingBadge.style.display = 'none';
    if (trackProgress) trackProgress.style.display = 'none';

    // Clear previous polling loop
    if (pollingInterval) {
        clearInterval(pollingInterval);
        pollingInterval = null;
    }

    // Load stops for selected bus (active trip stops, or this bus's assigned route if idle)
    fetchBusStops(currentBusId);

    // Fetch initial location and start polling every 2 seconds
    pollBusLocation(true);
    pollingInterval = setInterval(() => {
        pollBusLocation(false);
    }, 2000);
}
window.onBusChange = onBusChange;

/**
 * Populate Bus & Driver card from dropdown attributes (strictly scoped to currentBusId/currentRouteId)
 */
function updateBusDetailsFromDropdown() {
    const { selOpt: selectedOption, busMeta } = resolveBusRouteMetadata(currentBusId);

    const dbRoute = (window.ALL_ROUTES && currentRouteId != null)
        ? window.ALL_ROUTES.find(r => Number(r.id) === Number(currentRouteId))
        : null;

    const busNumber = (selectedOption && selectedOption.getAttribute('data-number'))
        || (busMeta && busMeta.busNumber)
        || (dbRoute && dbRoute.assignedBusNumber)
        || '--';
    const busName = (selectedOption && selectedOption.getAttribute('data-name'))
        || (busMeta && busMeta.busName)
        || (dbRoute && dbRoute.assignedBusName)
        || '--';
    const optRoute = selectedOption ? selectedOption.getAttribute('data-route-name') : null;
    const optDriver = selectedOption ? selectedOption.getAttribute('data-driver-name') : null;
    const optPhone = selectedOption ? selectedOption.getAttribute('data-driver-phone') : null;

    const routeName = (busMeta && busMeta.activeRouteName)
        || (optRoute && optRoute !== 'Not on active trip' ? optRoute : null)
        || ((dbRoute && dbRoute.routeName) ? dbRoute.routeName : 'Not on active trip');
    const driverName = (busMeta && busMeta.activeDriverName)
        || (optDriver && optDriver !== 'Not Assigned' ? optDriver : null)
        || ((dbRoute && dbRoute.assignedDriverName) ? dbRoute.assignedDriverName : 'Not Assigned');
    const driverPhone = (busMeta && busMeta.activeDriverPhone)
        || (optPhone && optPhone !== 'N/A' ? optPhone : null)
        || ((dbRoute && dbRoute.assignedDriverPhone) ? dbRoute.assignedDriverPhone : 'N/A');
    const isActive = busMeta
        ? (busMeta.activeTripId != null)
        : (selectedOption ? (selectedOption.getAttribute('data-active') === 'true') : false);

    const elBusNum = document.getElementById('dispBusNumber');
    const elBusName = document.getElementById('dispBusName');
    const elRouteName = document.getElementById('dispRouteName');
    const elDriverName = document.getElementById('dispDriverName');
    const elDriverPhone = document.getElementById('dispDriverPhone');
    const elPhoneLink = document.getElementById('dispDriverPhoneLink');

    if (elBusNum) elBusNum.innerText = busNumber;
    if (elBusName) elBusName.innerText = busName;
    if (elRouteName) elRouteName.innerText = routeName;
    if (elDriverName) elDriverName.innerText = driverName;
    if (elDriverPhone) elDriverPhone.innerText = driverPhone;
    if (elPhoneLink) elPhoneLink.href = driverPhone !== 'N/A' && driverPhone ? `tel:${driverPhone}` : '#';

    const statusBadge = document.getElementById('busTripStatusBadge');
    if (statusBadge) {
        if (isActive) {
            statusBadge.className = 'badge badge-success pulse-badge';
            statusBadge.innerText = 'Active On-Trip';
        } else {
            statusBadge.className = 'badge badge-secondary';
            statusBadge.innerText = 'Inactive / Idle';
        }
    }
}

let inFlightStopsSyncKey = null;

function clearRouteDisplayLayersOnly() {
    if (map) {
        try {
            stopMarkers.forEach(m => {
                if (m) map.removeLayer(m);
            });
            if (routePolyline) {
                map.removeLayer(routePolyline);
                routePolyline = null;
            }
            if (altRoutePolyline) {
                map.removeLayer(altRoutePolyline);
                altRoutePolyline = null;
            }
        } catch (e) {}
    }
    lastOrigGeomKey = null;
    lastRoutePolyCoords = null;
    lastNextStopSegCoords = null;
    lastAltGeomKey = null;
    stopMarkers = [];
}

function applyLoadedRouteStops(routeId, routeName, stops, originalGeom = null) {
    const normalized = Array.isArray(stops) ? stops.map((s, idx) => ({
        ...s,
        displayOrder: s.displayOrder != null ? s.displayOrder : (s.stopOrder != null ? s.stopOrder : (s.stop_order != null ? s.stop_order : (idx + 1)))
    })) : [];
    currentRouteStops = normalized;
    window.currentRouteStops = normalized;
    if (normalized.length > 0) {
        renderRouteStops(normalized);
        populateStopDropdown(normalized);
        populateAlarmStopDropdown(normalized);
        renderRoutePolyline(normalized, originalGeom);
        renderRouteStopsTimeline(normalized);
        renderTransitStationTimeline(normalized, routeName || `Route ${routeId}`);
        renderAllRoutesOverviewOnStudentMap();
    } else {
        clearRouteDisplayLayersOnly();
        renderEmptyStops();
        populateAlarmStopDropdown([]);
        renderTransitStationTimeline([], null);
        renderAllRoutesOverviewOnStudentMap();
    }
}

async function syncActiveTripRouteStops(busId, routeId, routeName = null, originalGeom = null) {
    if (!busId || !routeId) return;
    const syncKey = `${Number(busId)}:${Number(routeId)}`;
    if (inFlightStopsSyncKey === syncKey) return;
    inFlightStopsSyncKey = syncKey;
    try {
        let stops = [];
        try {
            const resp = await fetch(`/api/routes/${routeId}/stops`);
            const rData = await resp.json();
            if (rData && rData.success && Array.isArray(rData.stops) && rData.stops.length > 0) {
                stops = rData.stops;
            }
        } catch (e) {}

        if (stops.length === 0) {
            try {
                const bResp = await fetch(`/api/buses/${busId}/stops`);
                const bData = await bResp.json();
                if (bData && bData.success && bData.has_active_route && Number(bData.route_id) === Number(routeId) && Array.isArray(bData.stops)) {
                    stops = bData.stops;
                    if (!routeName && bData.route_name) routeName = bData.route_name;
                }
            } catch (e) {}
        }

        if (Number(busId) !== Number(currentBusId) || Number(routeId) !== Number(currentRouteId)) {
            return;
        }
        applyLoadedRouteStops(routeId, routeName, stops, originalGeom);
        if (lastKnownLocation && lastKnownLocation.latitude != null && lastKnownLocation.longitude != null && stops.length > 0) {
            const loc = lastKnownLocation;
            const lat = parseFloat(loc.latitude);
            const lon = parseFloat(loc.longitude);
            const speedVal = loc.speed != null ? Number(loc.speed) : 0;
            const ageSec = loc.age_seconds != null
                ? Math.max(0, Number(loc.age_seconds))
                : Math.max(0, Math.round((Date.now() - lastKnownLocationTimestampMs) / 1000));
            const isStale = Boolean(loc.is_stale || loc.isStale) || ageSec > 300;
            const isRerouted = Boolean(loc.is_rerouted) || loc.route_deviation_status === 'REROUTED';
            const isOffRoute = Boolean(loc.outside_scheduled_route || loc.off_route || loc.offRoute)
                || (loc.route_matched === false) || isRerouted || Boolean(loc.routing_unavailable);
            const timeAgoText = loc.time_ago || loc.timeAgo || formatStudentAgeText(ageSec);
            updateTransitLiveProgress(lat, lon, speedVal, timeAgoText, { location: loc }, !isRerouted && isOffRoute, loc.off_route_km != null ? Number(loc.off_route_km) : null);
            if (isStale) {
                const barText = document.getElementById('barNextStopText');
                if (barText) barText.innerText = 'Waiting for bus location...';
            }
            const etaTarget = userSelectedTargetStop ? selectedTargetStopId : (loc.next_stop_id || (lastActiveNextInfo && lastActiveNextInfo.targetStop ? lastActiveNextInfo.targetStop.id : null));
            if (etaTarget) {
                selectedTargetStopId = etaTarget;
                const targetSel = document.getElementById('targetStopSelect');
                if (targetSel) targetSel.value = String(etaTarget);
                fetchEta(currentBusId, etaTarget);
            }
        }
    } finally {
        if (inFlightStopsSyncKey === syncKey) inFlightStopsSyncKey = null;
    }
}

/**
 * Fetch and render sequential stops for the bus's active route (or its assigned route if idle)
 */
async function fetchBusStops(busId) {
    try {
        const response = await fetch(`/api/buses/${busId}/stops`);
        const data = await response.json();
        if (Number(busId) !== Number(currentBusId)) return;

        if (data.success && data.has_active_route && Array.isArray(data.stops) && data.stops.length > 0) {
            currentRouteId = data.route_id != null ? Number(data.route_id) : currentRouteId;
            const routeDropdown = document.getElementById('routeDropdownSelect');
            if (routeDropdown) {
                routeDropdown.value = currentRouteId != null ? String(currentRouteId) : '';
            }
            applyLoadedRouteStops(currentRouteId, data.route_name, data.stops, lastDynamicRouteCache.originalGeom);
            return;
        }

        // No active trip: show THIS bus's assigned route stops (if any), never retaining another bus's route
        const { routeId: ownRouteId } = resolveBusRouteMetadata(busId);
        currentRouteId = (ownRouteId != null && Number.isFinite(ownRouteId)) ? Number(ownRouteId) : null;
        const routeDropdown = document.getElementById('routeDropdownSelect');
        if (routeDropdown) {
            routeDropdown.value = currentRouteId != null ? String(currentRouteId) : '';
        }

        if (currentRouteId != null) {
            const rtResp = await fetch(`/api/routes/${currentRouteId}/stops`);
            const rtData = await rtResp.json();
            if (Number(busId) !== Number(currentBusId) || Number(ownRouteId) !== Number(currentRouteId)) return;
            if (rtData && rtData.success && Array.isArray(rtData.stops) && rtData.stops.length > 0) {
                const dbRoute = Array.isArray(window.ALL_ROUTES) ? window.ALL_ROUTES.find(r => Number(r.id) === Number(currentRouteId)) : null;
                applyLoadedRouteStops(currentRouteId, dbRoute ? dbRoute.routeName : null, rtData.stops, null);
                return;
            }
        }

        applyLoadedRouteStops(null, null, [], null);
    } catch (err) {
        console.error('[Error fetching stops]:', err);
        if (Number(busId) === Number(currentBusId)) {
            applyLoadedRouteStops(null, null, [], null);
        }
    }
}

/**
 * Render Stop markers on Leaflet map
 */
function buildStopDivIcon(stop, isNextStop) {
    const name = stop.stopName || stop.stop_name || 'Bus Stop';
    if (isNextStop) {
        return L.divIcon({
            className: 'custom-stop-div-icon',
            html: `<div class="tx-next-stop-wrap" id="stopPin-${stop.id}">
                <div class="tx-next-stop-callout">
                    <div class="tx-next-stop-callout-name">${escapeHtml(name)}</div>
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
        html: `<div class="tx-other-stop-pin" id="stopPin-${stop.id}"></div>`,
        iconSize: [14, 14],
        iconAnchor: [7, 13],
        popupAnchor: [0, -14]
    });
}

function updateActiveNextStopMarkers(nextStopId) {
    const normNext = nextStopId != null ? Number(nextStopId) : null;
    if (activeNextStopMarkerId === normNext) return;
    activeNextStopMarkerId = normNext;

    if (typeof L !== 'undefined') {
        stopMarkers.forEach(m => {
            if (!m || !m.__stopData) return;
            const isNext = normNext != null && Number(m.__stopData.id) === normNext;
            m.setIcon(buildStopDivIcon(m.__stopData, isNext));
            m.setZIndexOffset(isNext ? 800 : 100);
        });
    }
    if (window.StudentMapEngine && typeof window.StudentMapEngine.setNextStopId === 'function') {
        window.StudentMapEngine.setNextStopId(normNext);
    }
}

function renderRouteStops(stops) {
    if (window.StudentMapEngine && typeof window.StudentMapEngine.setRouteOverlay === 'function') {
        window.StudentMapEngine.setRouteOverlay(stops, null, activeNextStopMarkerId);
    }
    if (!map || typeof L === 'undefined') return;
    try {
        stopMarkers.forEach(m => {
            if (map && m) map.removeLayer(m);
        });
        stopMarkers = [];

        stops.forEach((stop, idx) => {
            const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
            const name = stop.stopName || stop.stop_name || 'Bus Stop';
            const isNext = activeNextStopMarkerId != null && Number(stop.id) === Number(activeNextStopMarkerId);
            const stopIcon = buildStopDivIcon(stop, isNext);

            const lat = parseFloat(stop.latitude);
            const lon = parseFloat(stop.longitude);
            if (!isNaN(lat) && !isNaN(lon)) {
                const marker = L.marker([lat, lon], { icon: stopIcon, zIndexOffset: isNext ? 800 : 100 }).addTo(map);
                marker.__stopData = stop;
                marker.__stopOrder = order;

                marker.bindPopup(`
                    <div style="font-family: inherit;">
                        <strong style="color: #1e40af;">Stop #${order}: ${escapeHtml(name)}</strong><br>
                        <button onclick="selectStopForEta(${stop.id})" style="margin-top: 6px; padding: 4px 8px; font-size: 11px; background: #1e40af; color: #fff; border: none; border-radius: 4px; cursor: pointer;">
                            <i class="fa-solid fa-calculator"></i> Calculate ETA Here
                        </button>
                    </div>
                `);

                marker.bindTooltip(`#${order} ${name}`, {
                    permanent: false,
                    direction: 'top',
                    offset: [0, -14]
                });

                marker.on('click', () => {
                    selectStopForEta(stop.id);
                });

                stopMarkers.push(marker);
            }
        });
    } catch (e) {
        console.warn('[renderRouteStops error]:', e);
    }
}

/**
 * Draw route polyline connecting consecutive stops
 */
function renderRoutePolyline(stops, geomCoords = null) {
    let resolvedLatLngs = [];
    if (Array.isArray(geomCoords) && geomCoords.length >= 2) {
        resolvedLatLngs = geomCoords
            .filter(pt => Array.isArray(pt) && pt.length >= 2 && !isNaN(parseFloat(pt[0])) && !isNaN(parseFloat(pt[1])))
            .map(pt => [parseFloat(pt[0]), parseFloat(pt[1])]);
    }
    if (resolvedLatLngs.length < 2 && stops && stops.length >= 2) {
        resolvedLatLngs = stops.map(s => [parseFloat(s.latitude), parseFloat(s.longitude)]).filter(pt => !isNaN(pt[0]) && !isNaN(pt[1]));
    }
    if (window.StudentMapEngine && typeof window.StudentMapEngine.setRouteOverlay === 'function' && resolvedLatLngs.length >= 2) {
        window.StudentMapEngine.setRouteOverlay(stops || currentRouteStops, resolvedLatLngs, activeNextStopMarkerId);
    }
    if (!map || typeof L === 'undefined') return;
    try {
        const latLngs = resolvedLatLngs;
        const geomKey = latLngs.length >= 2
            ? `${latLngs.length}:${latLngs[0][0].toFixed(5)},${latLngs[0][1].toFixed(5)}->${latLngs[latLngs.length - 1][0].toFixed(5)},${latLngs[latLngs.length - 1][1].toFixed(5)}`
            : 'empty';
        if (routePolyline && geomKey === lastOrigGeomKey) {
            return;
        }
        lastOrigGeomKey = geomKey;
        lastRoutePolyCoords = latLngs.length >= 2 ? latLngs : null;

        if (routeOutlinePolyline && map) {
            map.removeLayer(routeOutlinePolyline);
            routeOutlinePolyline = null;
        }
        if (routePolyline && map) {
            map.removeLayer(routePolyline);
            routePolyline = null;
        }

        if (latLngs.length >= 2) {
            if (currentTransitMapType === 'satellite') {
                routeOutlinePolyline = L.polyline(latLngs, {
                    color: '#ffffff',
                    weight: 8.5,
                    opacity: 0.95,
                    lineCap: 'round',
                    lineJoin: 'round'
                }).addTo(map);
            }
            routePolyline = L.polyline(latLngs, {
                color: '#2563eb',
                weight: 5,
                opacity: 0.94,
                lineCap: 'round',
                lineJoin: 'round'
            }).addTo(map);
        }
    } catch (e) {
        console.warn('[renderRoutePolyline error]:', e);
    }
}

function renderAlternativeRoutePolyline(geomCoords) {
    if (!map || typeof L === 'undefined') return;
    try {
        if (!Array.isArray(geomCoords) || geomCoords.length < 2) {
            if (altRoutePolyline) {
                map.removeLayer(altRoutePolyline);
                altRoutePolyline = null;
            }
            lastAltGeomKey = null;
            return;
        }
        const latLngs = geomCoords
            .filter(pt => Array.isArray(pt) && pt.length >= 2 && !isNaN(parseFloat(pt[0])) && !isNaN(parseFloat(pt[1])))
            .map(pt => [parseFloat(pt[0]), parseFloat(pt[1])]);
        if (latLngs.length < 2) return;

        const geomKey = `${latLngs.length}:${latLngs[0][0].toFixed(5)},${latLngs[0][1].toFixed(5)}->${latLngs[latLngs.length - 1][0].toFixed(5)},${latLngs[latLngs.length - 1][1].toFixed(5)}`;
        if (altRoutePolyline && geomKey === lastAltGeomKey) {
            return;
        }
        lastAltGeomKey = geomKey;

        if (altRoutePolyline) {
            map.removeLayer(altRoutePolyline);
            altRoutePolyline = null;
        }
        altRoutePolyline = L.polyline(latLngs, {
            color: '#ea580c',
            weight: 5,
            opacity: 0.92,
            lineCap: 'round'
        }).addTo(map);
        if (altRoutePolyline.bringToFront) {
            altRoutePolyline.bringToFront();
        }
    } catch (e) {
        console.warn('[renderAlternativeRoutePolyline error]:', e);
    }
}

/**
 * Populate stop selector dropdown
 */
function populateStopDropdown(stops) {
    const select = document.getElementById('targetStopSelect');
    select.innerHTML = '<option value="">-- Choose a stop to calculate ETA --</option>';

    stops.forEach((stop, idx) => {
        const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
        const name = stop.stopName || stop.stop_name || 'Bus Stop';
        const opt = document.createElement('option');
        opt.value = stop.id;
        opt.innerText = `Stop #${order}: ${name}`;
        select.appendChild(opt);
    });

    document.getElementById('stopCountBadge').innerText = `${stops.length} Stops`;
}

/**
 * Render Stops sequence in timeline card
 */
function renderRouteStopsTimeline(stops) {
    const container = document.getElementById('stopsTimeline');
    if (!stops || stops.length === 0) {
        renderEmptyStops();
        return;
    }

    let html = '';
    stops.forEach((stop, idx) => {
        const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
        const name = stop.stopName || stop.stop_name || 'Bus Stop';
        const isSelected = (stop.id === selectedTargetStopId);
        html += `
            <div class="timeline-item ${isSelected ? 'selected-stop' : ''}" onclick="selectStopForEta(${stop.id})">
                <span class="stop-sequence-dot">${order}</span>
                <span class="stop-name-text">${escapeHtml(name)}</span>
                <i class="fa-solid fa-chevron-right text-muted small"></i>
            </div>
        `;
    });

    container.innerHTML = html;
}

function renderEmptyStops() {
    const container = document.getElementById('stopsTimeline');
    container.innerHTML = `
        <div class="empty-state">
            <i class="fa-solid fa-map-pin"></i>
            <p>No active route stops loaded. Select a bus with an ongoing trip.</p>
        </div>
    `;
    document.getElementById('targetStopSelect').innerHTML = '<option value="">-- No active stops --</option>';
    document.getElementById('stopCountBadge').innerText = '0 Stops';
}

function clearRouteAndStops() {
    if (map) {
        try {
            stopMarkers.forEach(m => {
                if (m) map.removeLayer(m);
            });
            if (routeOutlinePolyline) {
                map.removeLayer(routeOutlinePolyline);
                routeOutlinePolyline = null;
            }
            if (routePolyline) {
                map.removeLayer(routePolyline);
                routePolyline = null;
            }
            if (altRoutePolyline) {
                map.removeLayer(altRoutePolyline);
                altRoutePolyline = null;
            }
            if (nextStopOutlinePolyline) {
                map.removeLayer(nextStopOutlinePolyline);
                nextStopOutlinePolyline = null;
            }
            if (nextStopSegmentPolyline) {
                map.removeLayer(nextStopSegmentPolyline);
                nextStopSegmentPolyline = null;
            }
            if (busMarker) {
                map.removeLayer(busMarker);
                busMarker = null;
            }
            if (busAccuracyCircle) {
                map.removeLayer(busAccuracyCircle);
                busAccuracyCircle = null;
            }
        } catch (e) {
            console.warn('[clearRouteAndStops warning]:', e);
        }
    }
    if (window.StudentMapEngine && typeof window.StudentMapEngine.clearRouteOverlay === 'function') {
        window.StudentMapEngine.clearRouteOverlay();
    }
    lastOrigGeomKey = null;
    lastRoutePolyCoords = null;
    lastNextStopSegCoords = null;
    lastAltGeomKey = null;
    lastNextSegKey = null;
    activeNextStopMarkerId = null;
    lastDynamicRouteCache = { routeVersion: null, deviationStatus: 'ON_ROUTE', originalGeom: null, activeGeom: null, rerouteReason: null, nextStopId: null, nextStopName: null };
    stopMarkers = [];
}

/**
 * Subscribe to real-time updates (Firebase RTDB onValue + SSE live stream) for selected bus
 */
let activeStudentUnsubscribe = null;
let subscribedBusId = null;

function cleanupStudentSubscriptions() {
    if (activeStudentUnsubscribe) {
        try { activeStudentUnsubscribe(); } catch (e) {}
        activeStudentUnsubscribe = null;
    }
    if (allBusesUnsubscribe) {
        try { allBusesUnsubscribe(); } catch (e) {}
        allBusesUnsubscribe = null;
    }
    if (pollingInterval) {
        clearInterval(pollingInterval);
        pollingInterval = null;
    }
    if (fleetSyncInterval) {
        clearInterval(fleetSyncInterval);
        fleetSyncInterval = null;
    }
    if (studentFreshnessInterval) {
        clearInterval(studentFreshnessInterval);
        studentFreshnessInterval = null;
    }
}

if (typeof window !== 'undefined' && window.addEventListener) {
    window.addEventListener('beforeunload', cleanupStudentSubscriptions);
}

function ensureStudentLiveSubscription(busId) {
    if (!busId || !window.FirebaseGpsSync) return;
    const numericBusId = Number(busId);
    if (subscribedBusId === numericBusId && (activeStudentUnsubscribe || pendingSubscriptionBusId === numericBusId)) return;

    if (activeStudentUnsubscribe) {
        try { activeStudentUnsubscribe(); } catch (e) {}
        activeStudentUnsubscribe = null;
    }
    subscribedBusId = numericBusId;
    pendingSubscriptionBusId = numericBusId;

    if (!studentFreshnessInterval) {
        studentFreshnessInterval = setInterval(checkStudentGpsFreshness, 2000);
    }

    window.FirebaseGpsSync.subscribeBus(
        numericBusId,
        (rawLoc, src) => {
            if (subscribedBusId !== numericBusId) return;
            if (rawLoc && rawLoc.trip_ended) {
                handleGpsUnavailable('Offline / trip ended — Driver ended the trip.');
                return;
            }
            if (!rawLoc || rawLoc.latitude == null || rawLoc.longitude == null) return;
            const parsedTs = rawLoc.updatedAtMs
                || (rawLoc.timestamp ? Date.parse(rawLoc.timestamp) : NaN);
            const updatedAtMs = Number.isFinite(parsedTs) ? parsedTs : Date.now();
            const ageSec = Math.max(0, Math.round((Date.now() - updatedAtMs) / 1000));
            const timeAgo = rawLoc.time_ago || formatStudentAgeText(ageSec);
            const isStale = ageSec > 300 || Boolean(rawLoc.is_stale);

            const sseVersion = rawLoc.route_version != null ? Number(rawLoc.route_version) : lastDynamicRouteCache.routeVersion;
            const sseDevStatus = rawLoc.route_deviation_status || lastDynamicRouteCache.deviationStatus || 'ON_ROUTE';
            const versionOrStatusChanged = (rawLoc.route_version != null && Number(rawLoc.route_version) !== lastDynamicRouteCache.routeVersion)
                || (rawLoc.route_deviation_status && rawLoc.route_deviation_status !== lastDynamicRouteCache.deviationStatus);

            applyStudentLiveTelemetry({
                success: true,
                location_available: true,
                location: {
                    latitude: rawLoc.latitude,
                    longitude: rawLoc.longitude,
                    accuracy: rawLoc.accuracy,
                    speed: rawLoc.speed != null ? rawLoc.speed : 0,
                    heading: rawLoc.heading != null ? rawLoc.heading : 0,
                    updated_at_ms: updatedAtMs,
                    age_seconds: ageSec,
                    time_ago: timeAgo,
                    is_stale: isStale,
                    route_version: sseVersion,
                    route_deviation_status: sseDevStatus,
                    is_rerouted: sseDevStatus === 'REROUTED',
                    routing_unavailable: sseDevStatus === 'ROUTING_UNAVAILABLE',
                    reroute_reason: rawLoc.reroute_reason || lastDynamicRouteCache.rerouteReason,
                    next_stop_id: rawLoc.next_stop_id || rawLoc.next_required_stop_id || lastDynamicRouteCache.nextStopId,
                    next_stop_name: rawLoc.next_stop_name || lastDynamicRouteCache.nextStopName,
                    original_route_geometry: lastDynamicRouteCache.originalGeom,
                    active_route_geometry: sseDevStatus === 'REROUTED' ? lastDynamicRouteCache.activeGeom : null
                },
                trip: {
                    id: rawLoc.trip_id || rawLoc.tripId,
                    route_id: rawLoc.route_id || rawLoc.routeId,
                    route_name: rawLoc.route_name || rawLoc.routeName,
                    driver_name: rawLoc.driver_name || rawLoc.driverName,
                    driver_phone: rawLoc.driver_phone || rawLoc.driverPhone,
                    bus_number: rawLoc.bus_number || rawLoc.busNumber,
                    bus_name: rawLoc.bus_name || rawLoc.busName
                }
            }, false);

            if (versionOrStatusChanged) {
                setTimeout(() => { pollBusLocation(false); }, 60);
            }
        },
        (statusInfo) => {
            const locEl = document.getElementById('dispBusLocation');
            if (statusInfo && statusInfo.error && statusInfo.firebaseReady === false) {
                console.warn('[Student Firebase Sync Notice]:', statusInfo.error);
            }
            if (locEl && locEl.dataset.waiting === 'true' && statusInfo && statusInfo.error) {
                locEl.title = `Sync status: ${statusInfo.error}`;
            }
        }
    ).then(unsub => {
        pendingSubscriptionBusId = null;
        if (subscribedBusId !== numericBusId) {
            try { unsub(); } catch (e) {}
            return;
        }
        activeStudentUnsubscribe = unsub;
    });
}

function formatStudentAgeText(ageSec) {
    if (ageSec < 5) return 'just now';
    if (ageSec < 60) return `${ageSec}s ago`;
    const mins = Math.floor(ageSec / 60);
    if (mins < 60) return `${mins}m ago`;
    return `${Math.floor(mins / 60)}h ago`;
}

function formatStudentClockTime(ms) {
    if (!ms || !Number.isFinite(ms)) return '';
    try {
        return new Date(ms).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
    } catch (e) {
        return '';
    }
}

function parseLocationTimestampMs(loc) {
    if (!loc) return Date.now();
    if (loc.updated_at_ms && Number.isFinite(Number(loc.updated_at_ms))) {
        return Number(loc.updated_at_ms);
    }
    if (loc.updatedAtMs && Number.isFinite(Number(loc.updatedAtMs))) {
        return Number(loc.updatedAtMs);
    }
    const rawTs = loc.recorded_at || loc.recordedAt || loc.timestamp;
    if (rawTs) {
        const parsed = Date.parse(rawTs);
        if (Number.isFinite(parsed)) return parsed;
    }
    if (loc.age_seconds != null && Number.isFinite(Number(loc.age_seconds))) {
        return Date.now() - Math.max(0, Number(loc.age_seconds)) * 1000;
    }
    return Date.now();
}

function checkStudentGpsFreshness() {
    if (!lastKnownLocation || !lastKnownLocationTimestampMs) return;
    const ageSec = Math.max(0, Math.round((Date.now() - lastKnownLocationTimestampMs) / 1000));
    const timeAgoText = formatStudentAgeText(ageSec);
    const clockStr = formatStudentClockTime(lastKnownLocationTimestampMs);
    const updatedTime = document.getElementById('lastUpdatedTime');
    if (updatedTime) updatedTime.innerText = clockStr ? `${clockStr} (${timeAgoText})` : timeAgoText;

    const banner = document.getElementById('gpsStatusBanner');
    const dot = document.getElementById('gpsPulseDot');
    const statusText = document.getElementById('gpsStatusText');
    const staleAlertBox = document.getElementById('staleAlertBox');
    const staleAlertText = document.getElementById('staleAlertText');

    // Keep displaying last received driver coordinates on active trip while escalating banner warning
    if (ageSec > 300) {
        if (banner) banner.className = 'gps-status-banner status-stale';
        if (dot) dot.className = 'status-indicator-dot dot-stale';
        if (statusText) statusText.innerText = `Offline / trip ended — Last GPS ${clockStr || timeAgoText} (${timeAgoText})`;
        if (staleAlertBox) staleAlertBox.style.display = 'flex';
        if (staleAlertText) {
            staleAlertText.innerText = `GPS data offline or trip ended (${timeAgoText}, received at ${clockStr || timeAgoText}).`;
        }
        if (window.StudentMapEngine && typeof window.StudentMapEngine.updateSignalStatus === 'function') {
            window.StudentMapEngine.updateSignalStatus('offline', `Offline / trip ended — Last GPS ${timeAgoText}`);
        }
        syncReferenceDashboardCards({
            headerSubtitle: 'Offline / trip ended',
            busStatusText: 'Offline / trip ended',
            busStatusState: 'offline',
            lastUpdatedMs: lastKnownLocationTimestampMs
        });
    } else if (ageSec >= 15) {
        if (banner) banner.className = 'gps-status-banner status-stale';
        if (dot) dot.className = 'status-indicator-dot dot-stale';
        if (statusText) statusText.innerText = `Signal weak — No GPS update for ${ageSec}s (${timeAgoText})`;
        if (staleAlertBox) staleAlertBox.style.display = 'flex';
        if (staleAlertText) staleAlertText.innerText = `Signal weak — No update received for ${ageSec}s. Waiting for next driver GPS fix...`;
        if (window.StudentMapEngine && typeof window.StudentMapEngine.updateSignalStatus === 'function') {
            window.StudentMapEngine.updateSignalStatus('weak', `Signal weak — Last update ${ageSec}s ago`);
        }
        syncReferenceDashboardCards({
            headerSubtitle: 'Signal weak',
            busStatusText: 'Signal weak',
            busStatusState: 'weak',
            lastUpdatedMs: lastKnownLocationTimestampMs
        });
    }
}

function applyStudentLiveTelemetry(data, isFirstLoad = false) {
    if (!data || !data.success) {
        handleGpsUnavailable('Offline — Failed to fetch bus telemetry.');
        return;
    }

    const payloadBusId = (data.bus && data.bus.id != null)
        ? Number(data.bus.id)
        : ((data.trip && (data.trip.bus_id != null || data.trip.busId != null))
            ? Number(data.trip.bus_id != null ? data.trip.bus_id : data.trip.busId)
            : null);
    if (payloadBusId != null && currentBusId != null && payloadBusId !== Number(currentBusId)) {
        return;
    }

    // Never display fake or hardcoded coordinates when trip has no valid driver coordinates yet
    if (!data.location_available || (!data.location && !data.bus_location)) {
        if (data.bus) {
            const busRouteId = data.bus.route_id != null ? Number(data.bus.route_id) : null;
            if (Number(currentRouteId) !== busRouteId) {
                currentRouteId = busRouteId;
                const routeDropdown = document.getElementById('routeDropdownSelect');
                if (routeDropdown) routeDropdown.value = busRouteId != null ? String(busRouteId) : '';
                if (busRouteId == null) {
                    applyLoadedRouteStops(null, null, [], null);
                } else {
                    fetchBusStops(currentBusId);
                }
            }
            if (data.bus.bus_number) document.getElementById('dispBusNumber').innerText = data.bus.bus_number;
            if (data.bus.bus_name) document.getElementById('dispBusName').innerText = data.bus.bus_name;
            document.getElementById('dispRouteName').innerText = data.bus.route_name || 'Not on active trip';
            if (data.bus.driver_name && data.bus.driver_name !== 'Not Assigned') {
                document.getElementById('dispDriverName').innerText = data.bus.driver_name;
            }
            if (data.bus.driver_phone) {
                document.getElementById('dispDriverPhone').innerText = data.bus.driver_phone;
                document.getElementById('dispDriverPhoneLink').href = `tel:${data.bus.driver_phone}`;
            }
            const statusBadge = document.getElementById('busTripStatusBadge');
            if (statusBadge) {
                statusBadge.className = data.bus.is_active_trip ? 'badge badge-success pulse-badge' : 'badge badge-secondary';
                statusBadge.innerText = data.bus.is_active_trip ? 'Active On-Trip' : 'Inactive / Idle';
            }
        }
        handleGpsUnavailable(data.message || 'Offline — Waiting for driver device to broadcast real-time GPS.', false, '--', Boolean(data.bus && data.bus.is_active_trip));
        return;
    }

    const loc = data.location || data.bus_location;
    const lat = (loc.latitude != null) ? parseFloat(loc.latitude) : null;
    const lon = (loc.longitude != null) ? parseFloat(loc.longitude) : null;
    if (lat === null || lon === null || isNaN(lat) || isNaN(lon) || (Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001)) {
        handleGpsUnavailable('Offline / trip ended — Waiting for valid driver GPS coordinates.', false, '--', Boolean(data.bus && data.bus.is_active_trip));
        return;
    }

    const incomingTripId = (data.trip && data.trip.id != null)
        ? data.trip.id
        : (loc.trip_id != null ? loc.trip_id : 'none');
    const incomingBusTripKey = `${currentBusId || payloadBusId || 'none'}:${incomingTripId}`;
    const incomingUpdatedAtMs = parseLocationTimestampMs(loc);
    if (lastAppliedBusTripKey !== incomingBusTripKey) {
        lastAppliedBusTripKey = incomingBusTripKey;
        lastAppliedUpdatedAtMs = 0;
        busMarkerCurrentLatLng = null;
        cancelModalBusAnimation();
    } else if (incomingUpdatedAtMs > 0 && lastAppliedUpdatedAtMs > 0 && incomingUpdatedAtMs <= lastAppliedUpdatedAtMs) {
        // Drop duplicate or out-of-order older fix so marker never jumps backwards
        return;
    }
    if (incomingUpdatedAtMs > 0) {
        lastAppliedUpdatedAtMs = incomingUpdatedAtMs;
    }

    lastKnownLocation = loc;
    window.lastKnownLocation = loc;
    lastKnownLocationTimestampMs = incomingUpdatedAtMs || Date.now();

    // Synchronize authoritative active trip route before drawing polylines/stops/ETA
    const tripObj = data.trip || null;
    const rawTripRouteId = tripObj && (tripObj.route_id != null ? tripObj.route_id : tripObj.routeId);
    const authRouteId = rawTripRouteId != null
        ? Number(rawTripRouteId)
        : (loc.scheduled_route_id != null ? Number(loc.scheduled_route_id) : null);
    const authRouteName = tripObj ? (tripObj.route_name || tripObj.routeName) : null;

    if (authRouteId != null && Number.isFinite(authRouteId)) {
        const routeChanged = Number(currentRouteId) !== authRouteId;
        if (routeChanged) {
            currentRouteId = authRouteId;
            selectedTargetStopId = null;
            userSelectedTargetStop = false;
            lastAutoEtaStopId = null;
            lastAutoEtaFetchMs = 0;
            lastActiveNextInfo = null;
            routeProgressState = {
                routeId: authRouteId, busId: currentBusId, direction: currentDirection,
                arrivedStopIds: new Set(), departedStopIds: new Set(), maxConfirmedPassedIdx: -1
            };
            const routeDropdown = document.getElementById('routeDropdownSelect');
            if (routeDropdown) routeDropdown.value = String(authRouteId);
            const { selOpt } = resolveBusRouteMetadata(currentBusId);
            if (selOpt) {
                selOpt.setAttribute('data-active', 'true');
                selOpt.setAttribute('data-route-id', String(authRouteId));
                if (authRouteName) selOpt.setAttribute('data-route-name', authRouteName);
            }
            clearRouteDisplayLayersOnly();
            currentRouteStops = [];
            window.currentRouteStops = [];
            syncActiveTripRouteStops(currentBusId, authRouteId, authRouteName, loc.original_route_geometry || null);
        } else if (!Array.isArray(currentRouteStops) || currentRouteStops.length === 0) {
            syncActiveTripRouteStops(currentBusId, authRouteId, authRouteName, loc.original_route_geometry || null);
        }
    }

    // If trip details are present, update UI cards & Active badge
    if (tripObj) {
        const t = tripObj;
        const rName = t.route_name || t.routeName;
        const dName = t.driver_name || t.driverName;
        const dPhone = t.driver_phone || t.driverPhone;
        const bNum = t.bus_number || t.busNumber;
        const bName = t.bus_name || t.busName;

        if (rName) document.getElementById('dispRouteName').innerText = rName;
        if (dName) document.getElementById('dispDriverName').innerText = dName;
        if (bNum) document.getElementById('dispBusNumber').innerText = bNum;
        if (bName) document.getElementById('dispBusName').innerText = bName;
        if (dPhone) {
            document.getElementById('dispDriverPhone').innerText = dPhone;
            document.getElementById('dispDriverPhoneLink').href = `tel:${dPhone}`;
        }
        const statusBadge = document.getElementById('busTripStatusBadge');
        if (statusBadge) {
            statusBadge.className = 'badge badge-success pulse-badge';
            statusBadge.innerText = 'Active On-Trip';
        }
    }

    const acc = (loc.accuracy != null && !isNaN(parseFloat(loc.accuracy))) ? Math.round(parseFloat(loc.accuracy)) : null;
    const ageSec = loc.age_seconds != null
        ? Math.max(0, Number(loc.age_seconds))
        : Math.max(0, Math.round((Date.now() - lastKnownLocationTimestampMs) / 1000));
    const timeAgoText = loc.time_ago || loc.timeAgo || formatStudentAgeText(ageSec);
    const clockStr = formatStudentClockTime(lastKnownLocationTimestampMs);
    const speedVal = loc.speed != null ? Number(loc.speed) : 0;
    const headingVal = loc.heading != null ? Number(loc.heading) : null;
    const isStale = Boolean(loc.is_stale || loc.isStale) || ageSec > 300;
    const isSignalWeak = !isStale && (ageSec >= 15 || (acc != null && acc > 150));

    // Update Bus Location Text Row with full human-readable location details + driver coordinates
    const locElem = document.getElementById('dispBusLocation');
    if (locElem) {
        locElem.dataset.waiting = 'false';
        const nearest = findNearestStopName(lat, lon);
        const accText = acc != null ? ` ±${acc}m` : '';
        const resolver = window.LocationLabelResolver;
        const locKey = resolver ? resolver.makeKey(lat, lon) : `${lat.toFixed(4)},${lon.toFixed(4)}`;
        locElem.dataset.locKey = locKey || '';

        const renderStudentBusLocationHtml = (geo) => {
            const coordsLine = `<span class="text-muted font-mono" style="font-size: 0.75rem;">GPS: ${lat.toFixed(5)}, ${lon.toFixed(5)}${accText}</span>`;
            const stopBadge = (geo && geo.nearest_stop_label)
                ? `<div class="small text-primary fw-semibold mt-1"><i class="fa-solid fa-signs-post me-1"></i>${escapeHtml(geo.nearest_stop_label)}</div>`
                : (nearest ? `<div class="small text-primary fw-semibold mt-1"><i class="fa-solid fa-signs-post me-1"></i>${escapeHtml(nearest)}</div>` : '');

            if (geo && geo.full_address) {
                const headline = geo.short_name || nearest || `${lat.toFixed(5)}, ${lon.toFixed(5)}`;
                const showFullLine = geo.full_address && geo.full_address !== headline;
                return `<div><strong>${escapeHtml(headline)}</strong></div>` +
                    (showFullLine ? `<div class="text-muted small" style="font-size: 0.78rem;">${escapeHtml(geo.full_address)}</div>` : '') +
                    stopBadge +
                    `<div>${coordsLine}</div>`;
            }
            if (nearest) {
                return `<div><strong>${escapeHtml(nearest)}</strong></div><div class="text-muted small" style="font-size: 0.78rem;">Fetching street address...</div><div>${coordsLine}</div>`;
            }
            return `<div><strong>Resolving current address...</strong></div><div>${coordsLine}</div>`;
        };

        const cachedGeo = resolver ? resolver.getCached(lat, lon) : null;
        locElem.innerHTML = renderStudentBusLocationHtml(cachedGeo);

        if (resolver && !cachedGeo && locKey) {
            resolver.resolve(lat, lon).then((geo) => {
                if (!geo || locElem.dataset.locKey !== locKey) return;
                locElem.innerHTML = renderStudentBusLocationHtml(geo);
            });
        }
    }

    // Update GPS Status Banner (Online vs Signal Weak vs Stale Warning — never overwrite active coordinates with Offline)
    const banner = document.getElementById('gpsStatusBanner');
    const dot = document.getElementById('gpsPulseDot');
    const statusText = document.getElementById('gpsStatusText');
    const updatedTime = document.getElementById('lastUpdatedTime');
    const staleAlertBox = document.getElementById('staleAlertBox');
    const staleAlertText = document.getElementById('staleAlertText');

    const nextStopInfo = findNextApproachingStop(lat, lon, acc);
    const localDevKm = nextStopInfo && nextStopInfo.routeDistKm != null ? nextStopInfo.routeDistKm : 0;
    const routeDeviationStatus = loc.route_deviation_status || loc.routeStatus || 'ON_ROUTE';
    const isRerouted = Boolean(loc.is_rerouted) || routeDeviationStatus === 'REROUTED';
    const isRoutingUnavail = Boolean(loc.routing_unavailable) || routeDeviationStatus === 'ROUTING_UNAVAILABLE';

    if (loc.route_version != null) lastDynamicRouteCache.routeVersion = Number(loc.route_version);
    lastDynamicRouteCache.deviationStatus = routeDeviationStatus;
    if (Array.isArray(loc.original_route_geometry) && loc.original_route_geometry.length >= 2) {
        lastDynamicRouteCache.originalGeom = loc.original_route_geometry;
    }
    if (isRerouted && Array.isArray(loc.active_route_geometry) && loc.active_route_geometry.length >= 2) {
        lastDynamicRouteCache.activeGeom = loc.active_route_geometry;
    } else if (!isRerouted) {
        lastDynamicRouteCache.activeGeom = null;
    }
    if (loc.reroute_reason) lastDynamicRouteCache.rerouteReason = loc.reroute_reason;
    if (loc.next_stop_id) lastDynamicRouteCache.nextStopId = loc.next_stop_id;
    if (loc.next_stop_name) lastDynamicRouteCache.nextStopName = loc.next_stop_name;
    const isOffRoute = Boolean(loc.outside_scheduled_route || loc.off_route || loc.offRoute)
        || (loc.route_matched === false)
        || isRerouted
        || isRoutingUnavail;
    const offRouteKm = loc.off_route_km != null ? Number(loc.off_route_km) : Number(localDevKm);
    const nextReqStopName = loc.next_stop_name || (nextStopInfo && nextStopInfo.stopName ? nextStopInfo.stopName : null);

    // Keep original road path as reference and render active alternative path during diversion
    if (Array.isArray(loc.original_route_geometry) && loc.original_route_geometry.length >= 2) {
        renderRoutePolyline(currentRouteStops, loc.original_route_geometry);
    }
    const effectiveAltGeom = (Array.isArray(loc.active_route_geometry) && loc.active_route_geometry.length >= 2)
        ? loc.active_route_geometry
        : lastDynamicRouteCache.activeGeom;
    if (isRerouted && Array.isArray(effectiveAltGeom) && effectiveAltGeom.length >= 2) {
        renderAlternativeRoutePolyline(effectiveAltGeom);
    } else if (!isRerouted) {
        renderAlternativeRoutePolyline(null);
    }

    // Update Trip Status Badge to reflect Stale GPS / Rerouted / Routing Unavailable clearly
    const tripStatusBadge = document.getElementById('busTripStatusBadge');
    if (tripStatusBadge && data.trip) {
        if (isStale) {
            tripStatusBadge.className = 'badge bg-warning text-dark';
            tripStatusBadge.innerText = 'Waiting for GPS';
        } else if (isRerouted) {
            tripStatusBadge.className = 'badge bg-warning text-dark';
            tripStatusBadge.innerText = `Rerouted (v${loc.route_version || 1})`;
        } else if (isRoutingUnavail) {
            tripStatusBadge.className = 'badge bg-danger';
            tripStatusBadge.innerText = 'Diverted (No Road Route)';
        } else {
            tripStatusBadge.className = 'badge badge-success pulse-badge';
            tripStatusBadge.innerText = 'Active On-Trip';
        }
    }

    if (updatedTime) updatedTime.innerText = clockStr ? `${clockStr} (${timeAgoText})` : timeAgoText;

    if (isRerouted) {
        if (banner) banner.className = 'gps-status-banner status-stale';
        if (dot) dot.className = 'status-indicator-dot dot-stale';
        if (statusText) {
            const accSuffix = acc != null ? `, ±${acc}m` : '';
            const nextStopNote = nextReqStopName ? ` — Next Stop: ${nextReqStopName}` : '';
            statusText.innerText = `Diverted (Rerouted v${loc.route_version || 1})${nextStopNote} · ${speedVal.toFixed(1)} km/h${accSuffix}`;
        }
        if (staleAlertBox) staleAlertBox.style.display = 'flex';
        if (staleAlertText) {
            const reasonText = loc.reroute_reason || `Bus took an alternative road (~${offRouteKm.toFixed(2)} km from planned path).`;
            const stopTail = nextReqStopName ? ` Heading to next scheduled stop: ${nextReqStopName}.` : '';
            staleAlertText.innerText = `Route Deviation Notice: ${reasonText}${stopTail} Original stops remain unchanged.`;
        }
    } else if (isRoutingUnavail) {
        if (banner) banner.className = 'gps-status-banner status-stale';
        if (dot) dot.className = 'status-indicator-dot dot-stale';
        if (statusText) {
            const accSuffix = acc != null ? `, ±${acc}m` : '';
            statusText.innerText = `Route Diverted — Routing Unavailable (Live GPS Active · ${speedVal.toFixed(1)} km/h${accSuffix})`;
        }
        if (staleAlertBox) staleAlertBox.style.display = 'flex';
        if (staleAlertText) {
            staleAlertText.innerText = `Alternative road path could not be calculated automatically. Showing live bus GPS location; ETA unavailable.`;
        }
    } else if (isOffRoute) {
        if (banner) banner.className = 'gps-status-banner status-stale';
        if (dot) dot.className = 'status-indicator-dot dot-stale';
        if (statusText) {
            const accSuffix = acc != null ? `, ±${acc}m` : '';
            const staleNote = isStale ? ` — Last GPS ${timeAgoText}` : ` · ${speedVal.toFixed(1)} km/h`;
            statusText.innerText = `Outside Scheduled Route (~${offRouteKm.toFixed(2)} km away)${staleNote}${accSuffix}`;
        }
        if (staleAlertBox) staleAlertBox.style.display = 'flex';
        if (staleAlertText) {
            const staleTail = isStale && clockStr ? ` (Last update ${timeAgoText} at ${clockStr}.)` : '';
            staleAlertText.innerText = `Outside Scheduled Route: Bus GPS (${lat.toFixed(5)}, ${lon.toFixed(5)}) is ~${offRouteKm.toFixed(2)} km away from the scheduled route corridor.${staleTail}`;
        }
    } else if (isStale) {
        if (banner) banner.className = 'gps-status-banner status-stale';
        if (dot) dot.className = 'status-indicator-dot dot-stale';
        if (statusText) {
            const accSuffix = acc != null ? ` (±${acc}m)` : '';
            statusText.innerText = `Offline / trip ended — Last GPS ${clockStr || timeAgoText} (${timeAgoText})${accSuffix}`;
        }
        if (staleAlertBox) staleAlertBox.style.display = 'flex';
        if (staleAlertText) {
            staleAlertText.innerText = `GPS offline or trip ended. Last update ${timeAgoText}${clockStr ? ` at ${clockStr}` : ''}.`;
        }
    } else if (isSignalWeak) {
        if (banner) banner.className = 'gps-status-banner status-stale';
        if (dot) dot.className = 'status-indicator-dot dot-stale';
        if (statusText) {
            statusText.innerText = ageSec >= 15
                ? `Signal weak — Last GPS ${timeAgoText}${acc != null ? ` (±${acc}m)` : ''}`
                : `Signal weak (Low Accuracy ±${acc}m) — ${speedVal.toFixed(1)} km/h`;
        }
        if (staleAlertBox) staleAlertBox.style.display = 'flex';
        if (staleAlertText) {
            staleAlertText.innerText = ageSec >= 15
                ? `Signal weak — Driver GPS update delayed (${timeAgoText}). Waiting for stronger signal...`
                : `Signal weak — Driver GPS accuracy is coarse (±${acc}m). Live marker radius indicates uncertainty.`;
        }
    } else {
        if (banner) banner.className = 'gps-status-banner status-active';
        if (dot) dot.className = 'status-indicator-dot dot-active';
        if (statusText) {
            const accSuffix = acc != null ? `, ±${acc}m` : '';
            statusText.innerText = `Live — Driver GPS active (${speedVal.toFixed(1)} km/h${accSuffix})`;
        }
        if (staleAlertBox) staleAlertBox.style.display = 'none';
    }

    // Sync real live driver GPS directly to embedded Google Maps / Interactive Navigation Engine
    if (window.StudentMapEngine && typeof window.StudentMapEngine.setLiveBusLocation === 'function') {
        window.StudentMapEngine.setLiveBusLocation({
            busId: currentBusId,
            tripId: (data.trip && data.trip.id) ? data.trip.id : null,
            busNumber: (data.trip && (data.trip.bus_number || data.trip.busNumber))
                || (document.getElementById('dispBusNumber') ? document.getElementById('dispBusNumber').innerText : 'College Bus'),
            latitude: lat,
            longitude: lon,
            accuracy: acc,
            speed: speedVal,
            heading: headingVal,
            updatedAtMs: lastKnownLocationTimestampMs,
            isStale: isStale,
            isSignalWeak: isSignalWeak,
            ageSec: ageSec,
            routeDeviationStatus: routeDeviationStatus,
            routeVersion: loc.route_version || 1,
            timeAgo: timeAgoText
        });
    }

    // Smoothly update Bus Marker Position, Heading & GPS Accuracy Circle without recreating markers/popups or resetting zoom
    const newCoords = [lat, lon];
    const overlay = document.getElementById('mapFullscreenOverlay');
    const isMapOpen = overlay && overlay.classList.contains('active');
    if (map) {
        const radiusMeters = Math.max(5, acc != null ? acc : 15);
        if (!busAccuracyCircle) {
            busAccuracyCircle = L.circle(newCoords, {
                radius: radiusMeters,
                color: (isStale || isSignalWeak) ? '#f59e0b' : '#2563eb',
                fillColor: (isStale || isSignalWeak) ? '#f59e0b' : '#3b82f6',
                fillOpacity: 0.14,
                weight: 1
            }).addTo(map);
        } else {
            busAccuracyCircle.setRadius(radiusMeters);
            busAccuracyCircle.setStyle({
                color: (isStale || isSignalWeak) ? '#f59e0b' : '#2563eb',
                fillColor: (isStale || isSignalWeak) ? '#f59e0b' : '#3b82f6'
            });
        }
        if (!busMarker) {
            createBusMarker(newCoords);
            if (isFollowingBusModal && (isFirstLoad || isMapOpen)) {
                map.panTo(newCoords, { animate: false });
            }
        }
        updateBusMarkerPopup(data, lat, lon, timeAgoText, speedVal);
        const modalDot = document.getElementById('busLiveLabelDot');
        if (modalDot) modalDot.classList.toggle('is-weak', isSignalWeak || isStale);
        animateModalBusMarker(lat, lon, speedVal, headingVal, acc);
    }

    const activeBusName = (data.trip && (data.trip.bus_name || data.trip.bus_number))
        || (document.getElementById('dispBusNumber') && document.getElementById('dispBusNumber').innerText !== '--' ? document.getElementById('dispBusNumber').innerText : '--');
    const activeRouteLabel = (data.trip && (data.trip.route_name || data.trip.routeName))
        || (document.getElementById('dispRouteName') ? document.getElementById('dispRouteName').innerText : '--');
    syncReferenceDashboardCards({
        busName: activeBusName,
        headerSubtitle: isStale ? 'Offline / trip ended' : (isSignalWeak ? 'Signal weak' : 'Live Tracking'),
        busStatusText: isStale ? 'Offline / trip ended' : (isRerouted ? 'Rerouted' : (isOffRoute ? 'Outside Route' : (isSignalWeak ? 'Signal weak' : 'On Route'))),
        busStatusState: isStale ? 'offline' : ((isSignalWeak || isRerouted || isOffRoute) ? 'weak' : 'live'),
        routeName: activeRouteLabel,
        lastUpdatedMs: lastKnownLocationTimestampMs
    });

    // Update Timeline Progress, Remaining Stop Distances & Bottom Sticky Bar
    updateTransitLiveProgress(lat, lon, speedVal, timeAgoText, data, !isRerouted && isOffRoute, offRouteKm);
    if (isStale) {
        const barText = document.getElementById('barNextStopText');
        const barTime = document.getElementById('barUpdatedText');
        if (barText) barText.innerText = 'Waiting for bus location...';
        if (barTime) barTime.innerText = `Last GPS ${timeAgoText}${clockStr ? ` (${clockStr})` : ''} — Not live`;
    }

    if (isRoutingUnavail) {
        document.getElementById('dispEtaMinutes').innerText = 'ETA unavailable';
        document.getElementById('dispEtaDistance').innerText = '--';
    } else if (!isRerouted && (isOffRoute || loc.route_matched === false)) {
        document.getElementById('dispEtaMinutes').innerText = 'Outside Scheduled Route';
        document.getElementById('dispEtaDistance').innerText = '--';
    } else {
        // Recalculate road distance & ETA using actual bus GPS (and active rerouted path when diverted)
        let etaStopId = userSelectedTargetStop ? selectedTargetStopId : null;
        if (!etaStopId && loc.next_stop_id) {
            etaStopId = loc.next_stop_id;
            selectedTargetStopId = etaStopId;
            const targetSel = document.getElementById('targetStopSelect');
            if (targetSel && targetSel.value !== String(etaStopId)) {
                targetSel.value = String(etaStopId);
            }
        } else if (!etaStopId && nextStopInfo && nextStopInfo.targetStop) {
            etaStopId = nextStopInfo.targetStop.id;
            selectedTargetStopId = etaStopId;
            const targetSel = document.getElementById('targetStopSelect');
            if (targetSel && targetSel.value !== String(etaStopId)) {
                targetSel.value = String(etaStopId);
            }
        } else if (!etaStopId) {
            etaStopId = selectedTargetStopId;
        }
        if (etaStopId) {
            fetchEta(currentBusId, etaStopId);
        }
    }

    // Check active Destination Alarm (for both on-route and rerouted trips heading to stops)
    if (!isOffRoute || isRerouted) {
        checkDestinationAlarm(lat, lon);
    }
}

/**
 * Poll live bus location from backend API and attach real-time Firebase/SSE stream
 */
async function pollBusLocation(isFirstLoad = false) {
    if (!isFirstLoad && isPollInFlight) return;
    isPollInFlight = true;
    const refreshIcons = document.querySelectorAll('#fabRefreshBtn i, #btnRefresh i');
    if (isFirstLoad) {
        refreshIcons.forEach(ic => ic.classList.add('fa-spin'));
    }

    try {
        // When no specific single bus is selected yet, refresh fleet status and any active nearby-bus search
        if (!currentBusId) {
            const buses = await refreshLiveBusDirectory();
            const eng = window.StudentMapEngine;
            if (isFirstLoad && eng && typeof eng.getStartLocation === 'function' && typeof eng.getSelectedDestination === 'function'
                    && eng.getStartLocation() && eng.getSelectedDestination()
                    && typeof eng.findNearbyBuses === 'function') {
                await eng.findNearbyBuses({ silentScroll: true });
            }

            const nowStr = new Date().toLocaleTimeString();
            const barUpdated = document.getElementById('barUpdatedText');
            const lastUpdated = document.getElementById('lastUpdatedTime');
            const barNext = document.getElementById('barNextStopText');
            if (barUpdated) barUpdated.innerText = `Refreshed at ${nowStr}`;
            if (lastUpdated) lastUpdated.innerText = nowStr;

            const freshCount = Array.isArray(buses) ? buses.filter(isFreshActiveBus).length : 0;
            const activeTripCount = Array.isArray(buses) ? buses.filter(b => b && b.activeTripId != null).length : 0;
            if (barNext && !(eng && eng.getStartLocation() && eng.getSelectedDestination())) {
                barNext.innerText = freshCount > 0
                    ? `Live Fleet: ${freshCount} bus(es) streaming live GPS`
                    : (activeTripCount > 0
                        ? `${activeTripCount} active trip(s) waiting for driver GPS`
                        : 'No buses on active trip right now');
            }
            if (isFirstLoad && typeof showToast === 'function') {
                showToast(freshCount > 0
                    ? `Refreshed: ${freshCount} live bus(es) active`
                    : 'Live bus directory refreshed');
            }
            return;
        }

        const polledBusId = Number(currentBusId);
        ensureStudentLiveSubscription(polledBusId);

        // Pass known cached route ID / version so 2-second polls stay ~1 KB instead of re-sending huge polylines
        const queryParts = [];
        if (currentRouteId != null && Array.isArray(lastDynamicRouteCache.originalGeom) && lastDynamicRouteCache.originalGeom.length >= 2) {
            queryParts.push(`known_route_id=${encodeURIComponent(currentRouteId)}`);
        }
        if (lastDynamicRouteCache.routeVersion != null
                && (lastDynamicRouteCache.deviationStatus !== 'REROUTED'
                    || (Array.isArray(lastDynamicRouteCache.activeGeom) && lastDynamicRouteCache.activeGeom.length >= 2))) {
            queryParts.push(`known_route_version=${encodeURIComponent(lastDynamicRouteCache.routeVersion)}`);
        }
        const qs = queryParts.length > 0 ? `?${queryParts.join('&')}` : '';

        // Always query the active bus's authoritative trip/route from backend (never send a stale route_id)
        const response = await fetch(`/api/buses/${polledBusId}/location${qs}`, { cache: 'no-store' });
        const data = await response.json();
        if (polledBusId !== Number(currentBusId)) return;
        applyStudentLiveTelemetry(data, isFirstLoad);
        if (isFirstLoad && typeof showToast === 'function') {
            showToast('Bus location refreshed');
        }
    } catch (err) {
        if (currentBusId) {
            console.error('[Telemetry polling error]:', err);
            handleGpsUnavailable('Network error connecting to tracking server.', false, '--', true);
        } else if (isFirstLoad && typeof showToast === 'function') {
            showToast('Unable to refresh right now');
        }
    } finally {
        isPollInFlight = false;
        if (isFirstLoad) {
            setTimeout(() => {
                refreshIcons.forEach(ic => ic.classList.remove('fa-spin'));
            }, 350);
        }
    }
}

/**
 * Handle GPS Unavailable / Failure state
 */
function handleGpsUnavailable(message, showStaleAlert = false, lastSeenText = '--', preserveLastIfActive = false) {
    const banner = document.getElementById('gpsStatusBanner');
    const dot = document.getElementById('gpsPulseDot');
    const statusText = document.getElementById('gpsStatusText');
    const updatedTime = document.getElementById('lastUpdatedTime');
    const staleAlertBox = document.getElementById('staleAlertBox');
    const staleAlertText = document.getElementById('staleAlertText');
    const locElem = document.getElementById('dispBusLocation');

    if (preserveLastIfActive && lastKnownLocation && busMarker) {
        const tsStr = lastKnownLocationTimestampMs ? formatStudentClockTime(lastKnownLocationTimestampMs) : lastSeenText;
        const ageSec = lastKnownLocationTimestampMs ? Math.max(0, Math.round((Date.now() - lastKnownLocationTimestampMs) / 1000)) : null;
        const ageTxt = ageSec != null ? formatStudentAgeText(ageSec) : (lastSeenText || '--');
        if (banner) banner.className = 'gps-status-banner status-stale';
        if (dot) dot.className = 'status-indicator-dot dot-stale';
        if (statusText) {
            statusText.innerText = `GPS Signal Interrupted — Last location at ${tsStr} (${ageTxt})`;
        }
        if (updatedTime) updatedTime.innerText = `${tsStr} (${ageTxt})`;
        if (staleAlertBox) staleAlertBox.style.display = 'flex';
        if (staleAlertText) {
            staleAlertText.innerText = `Temporary GPS/network interruption. Showing last updated bus location from ${tsStr} (${ageTxt}).`;
        }
        return;
    }

    lastKnownLocation = null;
    window.lastKnownLocation = null;
    lastKnownLocationTimestampMs = 0;
    lastAppliedBusTripKey = null;
    lastAppliedUpdatedAtMs = 0;
    busMarkerCurrentLatLng = null;
    cancelModalBusAnimation();
    setModalFollowBus(true);

    if (window.StudentMapEngine && typeof window.StudentMapEngine.clearLiveBusMarker === 'function') {
        window.StudentMapEngine.clearLiveBusMarker();
    }
    drawNextStopSegmentOnModal(null);
    updateActiveNextStopMarkers(null);
    syncReferenceDashboardCards({
        headerSubtitle: 'Waiting for GPS',
        nextStopName: '--',
        nextStopEta: '--',
        busStatusText: /ended/i.test(message) ? 'Offline / trip ended' : 'Waiting for GPS',
        busStatusState: 'offline',
        lastUpdatedMs: 0
    });

    if (banner) banner.className = 'gps-status-banner status-inactive';
    if (dot) dot.className = 'status-indicator-dot dot-inactive';
    if (statusText) {
        statusText.innerText = /Offline/i.test(message) ? message : `Offline / trip ended — ${message}`;
    }
    if (updatedTime) updatedTime.innerText = lastSeenText;
    if (staleAlertBox) {
        staleAlertBox.style.display = showStaleAlert ? 'flex' : 'none';
    }
    if (showStaleAlert && staleAlertText) {
        staleAlertText.innerText = `GPS coordinates outdated (Last received ${lastSeenText}). Driver's phone may have lost signal or ended the trip.`;
    }

    if (locElem) {
        locElem.dataset.waiting = 'true';
        locElem.innerText = 'Location unavailable';
    }

    if (busMarker && map) {
        map.removeLayer(busMarker);
        busMarker = null;
    }
    if (busAccuracyCircle && map) {
        map.removeLayer(busAccuracyCircle);
        busAccuracyCircle = null;
    }

    lastActiveNextInfo = null;
    const movingBadge = document.getElementById('movingBusBadge');
    const trackProgress = document.getElementById('transitTrackProgress');
    if (movingBadge) movingBadge.style.display = 'none';
    if (trackProgress) trackProgress.style.display = 'none';
    const barText = document.getElementById('barNextStopText');
    const barTime = document.getElementById('barUpdatedText');
    if (barText) barText.innerText = 'Waiting for live bus GPS location...';
    if (barTime) barTime.innerText = `Last checked ${lastSeenText || '--'}`;

    document.getElementById('dispEtaMinutes').innerText = '--';
    document.getElementById('dispEtaDistance').innerText = '--';
}

function findNearestStopName(lat, lon) {
    if (!currentRouteStops || currentRouteStops.length === 0) return null;
    let closest = null;
    let minDistanceKm = Infinity;

    currentRouteStops.forEach(s => {
        const sLat = parseFloat(s.latitude);
        const sLon = parseFloat(s.longitude);
        if (isNaN(sLat) || isNaN(sLon)) return;
        const dKm = calculateHaversine(lat, lon, sLat, sLon);
        if (dKm < minDistanceKm) {
            minDistanceKm = dKm;
            closest = s.stopName || s.stop_name;
        }
    });

    if (closest && minDistanceKm <= 2.5) {
        if (minDistanceKm <= 0.15) return `At ${closest}`;
        const distLabel = minDistanceKm < 1.0 ? `${Math.round(minDistanceKm * 1000)}m` : `${minDistanceKm.toFixed(2)} km`;
        return `Near ${closest} (${distLabel})`;
    }
    return null;
}

function escapeHtml(text) {
    if (!text) return '';
    return String(text)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#039;');
}

/**
 * Handle target stop selection for ETA calculation
 */
function onTargetStopChange(stopId) {
    selectStopForEta(stopId ? parseInt(stopId) : null, true);
}

function selectStopForEta(stopId, isManual = true) {
    selectedTargetStopId = stopId;
    userSelectedTargetStop = Boolean(isManual && stopId);

    // Synchronize dropdowns
    const select = document.getElementById('targetStopSelect');
    if (select && stopId) {
        select.value = stopId;
    }

    const alarmSelect = document.getElementById('alarmStopSelect');
    if (alarmSelect && stopId && !destinationAlarm.active) {
        alarmSelect.value = stopId;
    }

    // Refresh timeline list highlights
    renderRouteStopsTimeline(currentRouteStops);

    // Refresh stop map pin highlight
    stopMarkers.forEach(m => {
        const elem = (m && typeof m.getElement === 'function') ? m.getElement() : null;
        if (elem && elem.querySelector) {
            const pin = elem.querySelector('.stop-marker-pin');
            if (pin && pin.classList) pin.classList.remove('target-stop');
        }
    });

    if (stopId) {
        const targetPin = document.getElementById(`stopPin-${stopId}`);
        if (targetPin) {
            targetPin.classList.add('target-stop');
        }
        fetchEta(currentBusId, stopId);
    } else {
        document.getElementById('dispEtaMinutes').innerText = '--';
        document.getElementById('dispEtaDistance').innerText = '--';
    }
}

/**
 * Fetch ETA from backend using Haversine formula
 */
async function fetchEta(busId, stopId) {
    if (!busId || !stopId) return;

    try {
        const routeQuery = currentRouteId ? `&route_id=${encodeURIComponent(currentRouteId)}` : '';
        const response = await fetch(`/api/eta?bus_id=${busId}&stop_id=${stopId}${routeQuery}`);
        const data = await response.json();

        if (data.success && data.location_available) {
            if (data.eta_available === false || data.eta_text === 'ETA unavailable') {
                document.getElementById('dispEtaMinutes').innerText = 'ETA unavailable';
                document.getElementById('dispEtaDistance').innerText = '--';
                return;
            }
            if (data.outside_scheduled_route || data.off_route) {
                document.getElementById('dispEtaMinutes').innerText = 'Outside Scheduled Route';
                document.getElementById('dispEtaDistance').innerText = '--';
                return;
            }
            if (data.is_passed) {
                document.getElementById('dispEtaMinutes').innerText = 'Departed stop';
                document.getElementById('dispEtaDistance').innerText = '0.00';
                return;
            }
            const etaBase = data.eta_text || `${data.minutes} mins`;
            const etaClock = (!data.is_arrived && data.minutes != null && Number.isFinite(Number(data.minutes)))
                ? ` (ETA ${formatTime12h(new Date(), Number(data.minutes))})`
                : '';
            document.getElementById('dispEtaMinutes').innerText = `${etaBase}${etaClock}`;
            const distKm = Number(data.distance_km);
            document.getElementById('dispEtaDistance').innerText = Number.isFinite(distKm)
                ? (distKm < 1.0 ? `${distKm.toFixed(2)} (${Math.round(distKm * 1000)}m)` : distKm.toFixed(2))
                : data.distance_km;

            // Synchronize road distance back into the matching stop timeline row badge
            const row = document.getElementById(`timelineRow-${stopId}`);
            if (row) {
                const badge = row.querySelector('.stop-dist-badge');
                if (badge && Number.isFinite(distKm) && !badge.dataset.departed) {
                    const accNum = data.accuracy != null ? parseFloat(data.accuracy) : null;
                    const goodAcc = accNum == null || accNum <= 150;
                    if (data.is_arrived && goodAcc) {
                        badge.innerHTML = `<i class="fa-solid fa-location-dot small text-success me-1"></i>Arrived`;
                    } else if (distKm < 1.0) {
                        badge.innerHTML = `<i class="fa-solid fa-route small text-primary me-1"></i>${Math.round(distKm * 1000)} m road dist (${distKm.toFixed(2)} km)`;
                    } else {
                        badge.innerHTML = `<i class="fa-solid fa-route small text-primary me-1"></i>${distKm.toFixed(2)} km road dist`;
                    }
                }
            }
        } else {
            document.getElementById('dispEtaMinutes').innerText = 'N/A';
            document.getElementById('dispEtaDistance').innerText = '--';
        }
    } catch (err) {
        console.error('[ETA calculation error]:', err);
        document.getElementById('dispEtaMinutes').innerText = '--';
        document.getElementById('dispEtaDistance').innerText = '--';
    }
}

/**
 * Map utility buttons
 */
function recenterMap() {
    setModalFollowBus(true);
    if (lastKnownLocation && map) {
        const target = busMarkerCurrentLatLng || [parseFloat(lastKnownLocation.latitude), parseFloat(lastKnownLocation.longitude)];
        const targetZoom = Math.max(map.getZoom() || DEFAULT_ZOOM, 15);
        map.setView(target, targetZoom);
    } else if (map) {
        map.setView(PESIT_DEFAULT_COORDS, DEFAULT_ZOOM);
    }
}

function fitRouteBounds() {
    if (!map) return;
    const points = [];

    if (lastKnownLocation) {
        points.push([parseFloat(lastKnownLocation.latitude), parseFloat(lastKnownLocation.longitude)]);
    }

    currentRouteStops.forEach(s => points.push([s.latitude, s.longitude]));

    if (points.length > 0) {
        map.fitBounds(points, { padding: [50, 50] });
    }
}

/* ====================================================================
   TRANSITX - Destination Alarm & Proximity Alert System
   ==================================================================== */

let destinationAlarm = {
    active: false,
    stopId: null,
    stopName: '',
    thresholdKm: 1.0,
    soundEnabled: true,
    vibrateEnabled: true,
    isTriggered: false,
    snoozeUntil: 0
};

let audioCtx = null;
let alarmAudioInterval = null;

/**
 * Initialize / populate alarm stop dropdown
 */
function populateAlarmStopDropdown(stops) {
    const select = document.getElementById('alarmStopSelect');
    if (!select) return;

    const currentVal = select.value;
    select.innerHTML = '<option value="">-- Choose destination stop --</option>';

    if (!stops || stops.length === 0) return;

    stops.forEach((stop, idx) => {
        const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
        const name = stop.stopName || stop.stop_name || 'Bus Stop';
        const opt = document.createElement('option');
        opt.value = stop.id;
        opt.innerText = `Stop #${order}: ${name}`;
        if (currentVal && String(stop.id) === String(currentVal)) {
            opt.selected = true;
        } else if (!currentVal && selectedTargetStopId && String(stop.id) === String(selectedTargetStopId)) {
            opt.selected = true;
        }
        select.appendChild(opt);
    });

    restoreSavedAlarm();
}

/**
 * Restore saved alarm from localStorage
 */
function restoreSavedAlarm() {
    try {
        const saved = localStorage.getItem('transitx_destination_alarm');
        if (saved) {
            const parsed = JSON.parse(saved);
            if (parsed && parsed.active && parsed.stopId) {
                destinationAlarm = { ...destinationAlarm, ...parsed };
                updateAlarmUI(true);
            }
        }
    } catch (e) {
        console.warn('[Alarm] Could not restore alarm:', e);
    }
}

/**
 * Save alarm state to localStorage
 */
function saveAlarmState() {
    try {
        localStorage.setItem('transitx_destination_alarm', JSON.stringify(destinationAlarm));
    } catch (e) {
        console.warn('[Alarm] Could not save alarm state:', e);
    }
}

/**
 * Set and arm Destination Alarm
 */
function setDestinationAlarm() {
    const stopSelect = document.getElementById('alarmStopSelect');
    const radiusSelect = document.getElementById('alarmRadiusSelect');
    const chkSound = document.getElementById('chkAlarmSound');
    const chkVibrate = document.getElementById('chkAlarmVibrate');

    if (!stopSelect || !stopSelect.value) {
        alert('Please choose a destination bus stop for the alarm.');
        return;
    }

    const stopId = parseInt(stopSelect.value);
    const thresholdKm = parseFloat(radiusSelect ? radiusSelect.value : 1.0);
    const soundEnabled = chkSound ? chkSound.checked : true;
    const vibrateEnabled = chkVibrate ? chkVibrate.checked : true;

    // Get stop name from stops list
    let stopName = 'Selected Stop';
    const stopObj = currentRouteStops.find(s => s.id === stopId);
    if (stopObj) {
        stopName = stopObj.stopName || stopObj.stop_name || 'Selected Stop';
    } else if (stopSelect.selectedIndex >= 0) {
        stopName = stopSelect.options[stopSelect.selectedIndex].text.replace(/^Stop #\d+:\s*/, '');
    }

    // Request browser notification permission if not yet decided
    if ('Notification' in window && Notification.permission === 'default') {
        Notification.requestPermission();
    }

    // Prime Web Audio API on user click gesture so it can sound later without autoplay block
    getAudioContext();

    destinationAlarm = {
        active: true,
        stopId: stopId,
        stopName: stopName,
        thresholdKm: thresholdKm,
        soundEnabled: soundEnabled,
        vibrateEnabled: vibrateEnabled,
        isTriggered: false,
        snoozeUntil: 0
    };

    saveAlarmState();
    updateAlarmUI(true);

    // If bus location is already known, do an immediate check
    if (lastKnownLocation && lastKnownLocation.latitude && lastKnownLocation.longitude) {
        checkDestinationAlarm(parseFloat(lastKnownLocation.latitude), parseFloat(lastKnownLocation.longitude));
    }
}

/**
 * Cancel and disarm Destination Alarm
 */
function cancelDestinationAlarm() {
    stopAlarmAudio();
    destinationAlarm.active = false;
    destinationAlarm.isTriggered = false;
    saveAlarmState();
    updateAlarmUI(false);
}

/**
 * Update UI cards and badges based on alarm state
 */
function updateAlarmUI(isArmed) {
    const card = document.getElementById('destinationAlarmCard');
    const badge = document.getElementById('alarmStatusBadge');
    const armedBox = document.getElementById('alarmArmedBox');
    const configBox = document.getElementById('alarmConfigBox');
    const detail = document.getElementById('alarmArmedDetail');
    const threshLabel = document.getElementById('alarmThresholdLabel');

    if (isArmed && destinationAlarm.active) {
        if (card) card.classList.add('alarm-armed');
        if (badge) {
            badge.className = 'badge badge-warning pulse-badge';
            badge.innerHTML = '<i class="fa-solid fa-bell"></i> Armed';
        }
        if (armedBox) armedBox.style.display = 'block';
        if (configBox) configBox.style.display = 'none';
        if (detail) {
            detail.innerText = `Rings when bus is within ${destinationAlarm.thresholdKm} km of ${destinationAlarm.stopName}`;
        }
        if (threshLabel) {
            threshLabel.innerText = `<= ${destinationAlarm.thresholdKm} km`;
        }
    } else {
        if (card) card.classList.remove('alarm-armed');
        if (badge) {
            badge.className = 'badge badge-secondary';
            badge.innerText = 'Alarm Off';
        }
        if (armedBox) armedBox.style.display = 'none';
        if (configBox) configBox.style.display = 'block';
    }
}

/**
 * Haversine formula calculation in kilometers
 */
function calculateHaversine(lat1, lon1, lat2, lon2) {
    const R = 6371; // km
    const dLat = (lat2 - lat1) * Math.PI / 180;
    const dLon = (lon2 - lon1) * Math.PI / 180;
    const a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
              Math.cos(lat1 * Math.PI / 180) * Math.cos(lat2 * Math.PI / 180) *
              Math.sin(dLon / 2) * Math.sin(dLon / 2);
    const c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    return parseFloat((R * c).toFixed(2));
}

/**
 * Periodically evaluate bus distance against destination alarm
 */
function checkDestinationAlarm(busLat, busLon) {
    if (!destinationAlarm.active) return;

    // Find destination stop
    const targetStop = currentRouteStops.find(s => s.id === destinationAlarm.stopId);
    if (!targetStop) return;

    const stopLat = parseFloat(targetStop.latitude);
    const stopLon = parseFloat(targetStop.longitude);

    if (isNaN(stopLat) || isNaN(stopLon)) return;

    const distanceKm = calculateHaversine(busLat, busLon, stopLat, stopLon);

    // Update live distance indicator on dashboard
    const distElem = document.getElementById('alarmLiveDistance');
    if (distElem) {
        distElem.innerText = `${distanceKm} km`;
    }

    // Check if snooze period is currently active
    if (Date.now() < destinationAlarm.snoozeUntil) {
        return;
    }

    // Check threshold trigger
    if (distanceKm <= destinationAlarm.thresholdKm && !destinationAlarm.isTriggered) {
        triggerDestinationAlarm(destinationAlarm.stopName, distanceKm);
    }
}

/**
 * Fire the destination alarm alert (Sound + Vibration + Push Notification + Modal)
 */
function triggerDestinationAlarm(stopName, distanceKm) {
    destinationAlarm.isTriggered = true;

    // 1. Play Audio Alarm (repeats until dismissed)
    if (destinationAlarm.soundEnabled) {
        startAlarmAudio();
    }

    // 2. Trigger Mobile Hardware Vibration
    if (destinationAlarm.vibrateEnabled && 'vibrate' in navigator) {
        navigator.vibrate([400, 200, 400, 200, 800]);
    }

    // 3. Browser Push Notification
    if ('Notification' in window && Notification.permission === 'granted') {
        try {
            new Notification('TRANSITX Destination Alarm!', {
                body: `Your bus is within ${distanceKm} km of ${stopName}! Get ready to board or deboard.`,
                icon: '/img/bus-icon.png',
                tag: 'transitx-alarm'
            });
        } catch (e) {
            console.warn('[Notification error]:', e);
        }
    }

    // 4. Pop up high-contrast Modal Dialog
    const modal = document.getElementById('alarmTriggeredModal');
    const modalStop = document.getElementById('alarmModalStopName');
    const modalDist = document.getElementById('alarmModalDistance');
    const modalSub = document.getElementById('alarmTriggeredSub');

    if (modalStop) modalStop.innerText = stopName;
    if (modalDist) modalDist.innerText = `${distanceKm} km away`;
    if (modalSub) {
        modalSub.innerText = `Your college bus is approaching within ${destinationAlarm.thresholdKm} km of your stop!`;
    }
    if (modal) modal.style.display = 'flex';
}

/**
 * Dismiss and stop the alarm
 */
function dismissDestinationAlarm() {
    stopAlarmAudio();
    const modal = document.getElementById('alarmTriggeredModal');
    if (modal) modal.style.display = 'none';

    destinationAlarm.active = false;
    destinationAlarm.isTriggered = false;
    saveAlarmState();
    updateAlarmUI(false);
}

/**
 * Snooze alarm for given minutes
 */
function snoozeDestinationAlarm(minutes = 2) {
    stopAlarmAudio();
    const modal = document.getElementById('alarmTriggeredModal');
    if (modal) modal.style.display = 'none';

    destinationAlarm.isTriggered = false;
    destinationAlarm.snoozeUntil = Date.now() + (minutes * 60 * 1000);
    saveAlarmState();

    alert(`Alarm snoozed for ${minutes} minutes.`);
}

/**
 * Web Audio API synthesized alert sound (Chime / Triple-Tone Siren)
 */
function getAudioContext() {
    if (!audioCtx) {
        const AudioContextClass = window.AudioContext || window.webkitAudioContext;
        if (AudioContextClass) {
            audioCtx = new AudioContextClass();
        }
    }
    if (audioCtx && audioCtx.state === 'suspended') {
        audioCtx.resume();
    }
    return audioCtx;
}

function playAlarmBeepSequence() {
    const ctx = getAudioContext();
    if (!ctx) return;

    const playTone = (freq, startTime, duration) => {
        try {
            const osc = ctx.createOscillator();
            const gain = ctx.createGain();
            osc.type = 'triangle';
            osc.frequency.setValueAtTime(freq, ctx.currentTime + startTime);
            gain.gain.setValueAtTime(0.4, ctx.currentTime + startTime);
            gain.gain.exponentialRampToValueAtTime(0.01, ctx.currentTime + startTime + duration);
            osc.connect(gain);
            gain.connect(ctx.destination);
            osc.start(ctx.currentTime + startTime);
            osc.stop(ctx.currentTime + startTime + duration);
        } catch (e) {
            console.warn('[Audio play tone error]:', e);
        }
    };

    // Synthesize 3 rapid rising alert tones (880Hz, 1175Hz, 1568Hz)
    playTone(880, 0, 0.15);
    playTone(1175, 0.18, 0.15);
    playTone(1568, 0.36, 0.25);
}

function startAlarmAudio() {
    stopAlarmAudio();
    playAlarmBeepSequence();
    alarmAudioInterval = setInterval(playAlarmBeepSequence, 1200);
}

function stopAlarmAudio() {
    if (alarmAudioInterval) {
        clearInterval(alarmAudioInterval);
        alarmAudioInterval = null;
    }
}

/**
 * Test button preview sound
 */
function testAlarmSound() {
    getAudioContext();
    playAlarmBeepSequence();
    if ('vibrate' in navigator) {
        navigator.vibrate([200, 100, 200]);
    }
}

/* ====================================================================
   Where-is-my-Train Style Timeline & Map Overlay (Screenshots 1 & 2)
   ==================================================================== */

/**
 * Toggle between Station Timeline View (Screenshot 1) and Full Map View (Screenshot 2)
 */
function toggleMapView(showMap) {
    console.log('[TRANSITX] toggleMapView called:', showMap);
    const overlay = document.getElementById('mapFullscreenOverlay');
    if (!overlay) {
        console.warn('[TRANSITX] mapFullscreenOverlay not found');
        return;
    }

    if (showMap) {
        overlay.classList.add('active');
        document.body.style.overflow = 'hidden';

        // Ensure map is initialized
        if (!map) {
            try {
                initLeafletMap();
            } catch (e) {
                console.warn('initLeafletMap during toggleMapView error:', e);
            }
        }
        if (map) {
            renderAllRoutesOverviewOnStudentMap();
            if (currentRouteStops && currentRouteStops.length > 0) {
                renderRouteStops(currentRouteStops);
                renderRoutePolyline(currentRouteStops, lastDynamicRouteCache.originalGeom || null);
            }
            if (lastDynamicRouteCache.deviationStatus === 'REROUTED' && Array.isArray(lastDynamicRouteCache.activeGeom) && lastDynamicRouteCache.activeGeom.length >= 2) {
                renderAlternativeRoutePolyline(lastDynamicRouteCache.activeGeom);
            }
        }

        setTimeout(() => {
            if (map) {
                map.invalidateSize();
                if (lastKnownLocation && lastKnownLocation.latitude != null && lastKnownLocation.longitude != null) {
                    const bLat = parseFloat(lastKnownLocation.latitude);
                    const bLon = parseFloat(lastKnownLocation.longitude);
                    if (!isNaN(bLat) && !isNaN(bLon)) {
                        const coords = [bLat, bLon];
                        if (!busMarker) {
                            createBusMarker(coords);
                            updateBusMarkerPopup({ location: lastKnownLocation }, bLat, bLon, lastKnownLocation.time_ago || 'just now', Number(lastKnownLocation.speed || 0));
                        } else {
                            busMarker.setLatLng(coords);
                        }
                        map.setView(coords, 14);
                        if (busMarker) {
                            busMarker.openPopup();
                        }
                        return;
                    }
                }
                if (currentRouteStops && currentRouteStops.length > 0) {
                    fitRouteBounds();
                } else {
                    map.setView(PESIT_DEFAULT_COORDS, DEFAULT_ZOOM);
                }
            }
        }, 200);
    } else {
        overlay.classList.remove('active');
        document.body.style.overflow = '';
    }
}
window.toggleMapView = toggleMapView;
window.getCurrentSelectedBusId = () => currentBusId;

/**
 * Format 12-hour time (e.g. 6:44 PM)
 */
function formatTime12h(baseDate, addMinutes) {
    const d = new Date(baseDate.getTime() + addMinutes * 60000);
    let hours = d.getHours();
    const minutes = d.getMinutes();
    const ampm = hours >= 12 ? 'PM' : 'AM';
    hours = hours % 12;
    hours = hours ? hours : 12;
    const strMinutes = minutes < 10 ? '0' + minutes : minutes;
    return `${hours}:${strMinutes} ${ampm}`;
}

function parseDepartureTimeToDate(timeStr) {
    const now = new Date();
    if (!timeStr) {
        return new Date(now.getFullYear(), now.getMonth(), now.getDate(), 8, 0, 0);
    }
    try {
        const parts = timeStr.trim().split(/[:\s]/);
        if (parts.length >= 2) {
            let h = parseInt(parts[0], 10);
            let m = parseInt(parts[1], 10);
            const isPM = timeStr.toUpperCase().includes('PM');
            const isAM = timeStr.toUpperCase().includes('AM');
            if (isPM && h < 12) h += 12;
            if (isAM && h === 12) h = 0;
            return new Date(now.getFullYear(), now.getMonth(), now.getDate(), h, m, 0);
        }
    } catch (e) {}
    return new Date(now.getFullYear(), now.getMonth(), now.getDate(), 8, 0, 0);
}

// Official Timetable Schedules for PESITM College Bus Commute (Morning Arrival at Campus)
const ROUTE_SCHEDULES = {
    6: [ // Route 6: Tiptur (Manchenahalli Cross) -> PESITM Campus (16 stops)
        { arr: '06:45 AM', dep: '06:46 AM' }, // 1. Tiptur (Manchenahalli Cross)
        { arr: '06:55 AM', dep: '06:58 AM' }, // 2. Tiptur KSRTC Bus Stand
        { arr: '07:25 AM', dep: '07:28 AM' }, // 3. Arsikere KSRTC Bus Stand
        { arr: '07:44 AM', dep: '07:46 AM' }, // 4. Banavara Junction (NH-69)
        { arr: '08:06 AM', dep: '08:08 AM' }, // 5. Kadur KSRTC Bus Stand
        { arr: '08:15 AM', dep: '08:17 AM' }, // 6. Birur Junction (B.H. Road)
        { arr: '08:35 AM', dep: '08:37 AM' }, // 7. Tarikere Town Bus Stand
        { arr: '08:52 AM', dep: '08:53 AM' }, // 8. Bhadravathi (Hutha Colony)
        { arr: '08:57 AM', dep: '08:59 AM' }, // 9. Bhadravathi KSRTC Bus Stand
        { arr: '09:05 AM', dep: '09:06 AM' }, // 10. Nidige Industrial Area Cross
        { arr: '09:12 AM', dep: '09:13 AM' }, // 11. Vidyanagar Junction (Shivamogga)
        { arr: '09:16 AM', dep: '09:17 AM' }, // 12. Gopi Circle (Nehru Road)
        { arr: '09:21 AM', dep: '09:22 AM' }, // 13. Alkola Circle (Sagar Road)
        { arr: '09:24 AM', dep: '09:25 AM' }, // 14. Navule Bypass / Ring Road
        { arr: '09:27 AM', dep: '09:28 AM' }, // 15. Kotegangoor Post
        { arr: '09:30 AM', dep: '09:30 AM' }  // 16. PESITM Campus Main Gate
    ],
    1: [ // Route 1: Shivamogga KSRTC to PESITM Campus
        { arr: '08:25 AM', dep: '08:26 AM' },
        { arr: '08:32 AM', dep: '08:33 AM' },
        { arr: '08:42 AM', dep: '08:43 AM' },
        { arr: '08:48 AM', dep: '08:49 AM' },
        { arr: '08:54 AM', dep: '08:55 AM' },
        { arr: '09:00 AM', dep: '09:00 AM' }
    ],
    2: [ // Route 2: Railway Station to PESITM Campus
        { arr: '08:20 AM', dep: '08:21 AM' },
        { arr: '08:27 AM', dep: '08:28 AM' },
        { arr: '08:36 AM', dep: '08:37 AM' },
        { arr: '08:46 AM', dep: '08:47 AM' },
        { arr: '08:58 AM', dep: '08:58 AM' }
    ],
    3: [ // Route 3: Vidyanagar to PESITM Campus
        { arr: '08:15 AM', dep: '08:16 AM' },
        { arr: '08:25 AM', dep: '08:26 AM' },
        { arr: '08:35 AM', dep: '08:36 AM' },
        { arr: '08:45 AM', dep: '08:46 AM' },
        { arr: '08:55 AM', dep: '08:55 AM' }
    ],
    4: [ // Route 4: Arenakoppa to PESITM Campus
        { arr: '08:10 AM', dep: '08:11 AM' },
        { arr: '08:22 AM', dep: '08:23 AM' },
        { arr: '08:34 AM', dep: '08:35 AM' },
        { arr: '08:44 AM', dep: '08:45 AM' },
        { arr: '08:52 AM', dep: '08:52 AM' }
    ],
    5: [ // Route 5: Bhadravathi to PESITM Campus
        { arr: '08:00 AM', dep: '08:02 AM' },
        { arr: '08:12 AM', dep: '08:13 AM' },
        { arr: '08:24 AM', dep: '08:25 AM' },
        { arr: '08:36 AM', dep: '08:37 AM' },
        { arr: '08:48 AM', dep: '08:48 AM' }
    ],
    10: [ // Route 10: Old town (Bhadravathi) -> PESITM Campus (26 stops, Official Sheet)
        { arr: '06:41 AM', dep: '06:41 AM' }, // 1. Siddharudha nagar
        { arr: '06:41 AM', dep: '06:42 AM' }, // 2. Kanchibaglu
        { arr: '06:45 AM', dep: '06:45 AM' }, // 3. Hosmane last circle
        { arr: '06:45 AM', dep: '06:45 AM' }, // 4. Hosmane tamil school
        { arr: '06:46 AM', dep: '06:46 AM' }, // 5. Hosmane bhovi colony(Temple)
        { arr: '06:47 AM', dep: '06:48 AM' }, // 6. Rangappa Circle
        { arr: '06:49 AM', dep: '06:49 AM' }, // 7. Madhavchari circle
        { arr: '06:49 AM', dep: '06:50 AM' }, // 8. Market
        { arr: '06:51 AM', dep: '06:51 AM' }, // 9. Halappa Circle
        { arr: '06:52 AM', dep: '06:52 AM' }, // 10. KSRTC bus stand
        { arr: '06:53 AM', dep: '06:53 AM' }, // 11. Hutta stop
        { arr: '06:54 AM', dep: '06:54 AM' }, // 12. Vidhyadhiraja (ITI)
        { arr: '06:55 AM', dep: '06:56 AM' }, // 13. kadada katte
        { arr: '07:00 AM', dep: '07:00 AM' }, // 14. Bilki cross
        { arr: '07:01 AM', dep: '07:01 AM' }, // 15. JD katte
        { arr: '07:02 AM', dep: '07:02 AM' }, // 16. Old JD katte
        { arr: '07:04 AM', dep: '07:04 AM' }, // 17. Dairy
        { arr: '07:05 AM', dep: '07:06 AM' }, // 18. Machenhalli (KEONICS)
        { arr: '07:09 AM', dep: '07:10 AM' }, // 19. Bidre (malnad hsptl)
        { arr: '07:12 AM', dep: '07:12 AM' }, // 20. Nidge
        { arr: '07:14 AM', dep: '07:14 AM' }, // 21. Jail road (sogane cross)
        { arr: '07:16 AM', dep: '07:16 AM' }, // 22. Malavagoppa Bakery
        { arr: '07:18 AM', dep: '07:19 AM' }, // 23. Malavagoppa temple
        { arr: '07:21 AM', dep: '07:22 AM' }, // 24. Sugar Factory
        { arr: '07:25 AM', dep: '07:26 AM' }, // 25. Harige
        { arr: '07:45 AM', dep: '07:45 AM' }  // 26. PESITM Campus (College)
    ]
};
window.ROUTE_SCHEDULES = ROUTE_SCHEDULES;

let lastActiveNextInfo = null;

/**
 * Render Screenshot 1: Vertical Route Stations Timeline
 */
function renderTransitStationTimeline(stops, routeName) {
    const container = document.getElementById('transitStopsContainer');
    const titleElem = document.getElementById('timelineRouteTitle');

    if (titleElem && routeName) {
        titleElem.innerText = routeName;
    }

    if (!container) return;

    if (!stops || stops.length === 0) {
        container.innerHTML = `
            <div class="p-4 text-center text-muted">
                <i class="fa-solid fa-map-pin fa-2x mb-2"></i>
                <p>No active route stops loaded. Please select a bus on an active journey.</p>
            </div>
        `;
        const badge = document.getElementById('movingBusBadge');
        if (badge) badge.style.display = 'none';
        return;
    }

    currentRouteStops = stops;
    window.currentRouteStops = stops;

    // Calculate cumulative distances
    let cumDist = 0;
    stops[0].cumKm = 0;
    for (let i = 1; i < stops.length; i++) {
        const d = calculateHaversine(
            parseFloat(stops[i - 1].latitude), parseFloat(stops[i - 1].longitude),
            parseFloat(stops[i].latitude), parseFloat(stops[i].longitude)
        );
        cumDist += d;
        stops[i].cumKm = parseFloat(cumDist.toFixed(1));
    }

    // Determine official scheduled timings
    const rId = currentRouteId || currentBusId || 1;
    let departureTimeStr = (currentDirection === 'reverse') ? '04:30 PM' : '08:00 AM';
    if (currentDirection !== 'reverse' && currentResolvedRoute && currentResolvedRoute.departureTime) {
        departureTimeStr = currentResolvedRoute.departureTime;
    } else if (currentDirection !== 'reverse' && window.ALL_ROUTES && window.ALL_ROUTES.length > 0) {
        const found = window.ALL_ROUTES.find(r => r.id === rId);
        if (found && found.departureTime) departureTimeStr = found.departureTime;
    }
    const baseDate = parseDepartureTimeToDate(departureTimeStr);
    const predefinedSchedule = (currentDirection === 'reverse') ? null : ROUTE_SCHEDULES[rId];

    let html = '';
    stops.forEach((stop, idx) => {
        const order = stop.displayOrder != null ? stop.displayOrder : (stop.stopOrder != null ? stop.stopOrder : (stop.stop_order != null ? stop.stop_order : (idx + 1)));
        const name = stop.stopName || stop.stop_name || 'Bus Stop';

        let schedArr, schedDep;
        if (idx === 0) {
            schedArr = formatTime12h(baseDate, 0);
            schedDep = formatTime12h(baseDate, 1);
        } else if (predefinedSchedule && predefinedSchedule[idx]) {
            schedArr = predefinedSchedule[idx].arr;
            schedDep = predefinedSchedule[idx].dep;
        } else {
            const arrMinutes = Math.max(1, Math.round((stop.cumKm / 35) * 60));
            schedArr = formatTime12h(baseDate, arrMinutes);
            schedDep = formatTime12h(baseDate, arrMinutes + 1);
        }

        stop.schedArr = schedArr;
        stop.schedDep = schedDep;

        html += `
            <div class="transit-stop-row" id="timelineRow-${stop.id}" data-stop-id="${stop.id}" data-stop-order="${order}">
                <!-- Left Column: Arrival -->
                <div class="stop-col-arrival">
                    <span class="stop-time-scheduled">${schedArr}</span>
                    <span class="stop-time-actual on-time" id="actualArr-${stop.id}">${schedArr}</span>
                </div>

                <!-- Node Circle on Line -->
                <div class="stop-col-node">
                    <div class="stop-track-node" id="trackNode-${stop.id}"></div>
                </div>

                <!-- Center Column: Stop Details -->
                <div class="stop-col-details">
                    <div class="stop-name-title">${escapeHtml(name)}</div>
                    <div class="stop-meta-line">
                        <span class="stop-dist-badge">-- km from bus</span>
                        <span class="stop-platform-pill">Stop ${order} <i class="fa-solid fa-pen small"></i></span>
                    </div>
                    <div class="d-flex gap-2 flex-wrap mt-1">
                        <a href="https://www.google.com/maps/dir/?api=1&destination=${stop.latitude},${stop.longitude}" target="_blank" class="stop-directions-pill" title="Get Directions in Google Maps">
                            <svg viewBox="0 0 48 48" width="14" height="14" style="flex-shrink:0;">
                                <path fill="#4885ed" d="M24 4c-7.73 0-14 6.27-14 14 0 10.5 14 26 14 26s14-15.5 14-26c0-7.73-6.27-14-14-14zm0 19c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5z"/>
                                <path fill="#34a853" d="M24 23c-2.76 0-5-2.24-5-5 0-.58.11-1.13.29-1.64L14.7 11.77C12.38 14.12 11 17.37 11 21c0 6.84 5.34 14.93 13 22.86V23z"/>
                                <path fill="#fbbc05" d="M24 4v9c1.38 0 2.63.56 3.54 1.46l4.59-4.59C30.28 8.04 27.29 7 24 4z"/>
                                <path fill="#ea4335" d="M24 4c-3.29 0-6.28 1.04-8.13 2.87l4.59 4.59C21.37 10.56 22.62 10 24 10V4z"/>
                            </svg>
                            Get directions
                        </a>
                        <button type="button" class="stop-alarm-shortcut" onclick="quickSetAlarmForStop(${stop.id})" title="Set Destination Alarm for this stop">
                            <i class="fa-solid fa-bell"></i> Set Alarm
                        </button>
                    </div>
                </div>

                <!-- Right Column: Departure -->
                <div class="stop-col-departure">
                    <span class="stop-time-scheduled">${schedDep}</span>
                    <span class="stop-time-actual on-time" id="actualDep-${stop.id}">${schedDep}</span>
                </div>
            </div>
        `;
    });

    container.innerHTML = html;
    renderRightProgressTimeline(stops, null);

    // Trigger initial positioning once DOM is rendered
    setTimeout(() => {
        if (lastKnownLocation && lastKnownLocation.latitude) {
            updateTransitLiveProgress(
                parseFloat(lastKnownLocation.latitude),
                parseFloat(lastKnownLocation.longitude),
                lastKnownLocation.speed || 0,
                lastKnownLocation.time_ago || 'just now',
                { location: lastKnownLocation }
            );
        } else if (stops.length > 0) {
            positionMovingBusBadge(0, 0, 0);
        }
    }, 50);
}

/**
 * Determine which segment and stop the bus is actively progressing towards
 * using perpendicular vector projection on the highway route
 */
function findNextApproachingStop(busLat, busLon, accMeters = null) {
    if (!currentRouteStops || currentRouteStops.length === 0) return null;

    if (routeProgressState.routeId !== currentRouteId || routeProgressState.direction !== currentDirection) {
        routeProgressState = {
            routeId: currentRouteId,
            busId: currentBusId,
            direction: currentDirection,
            arrivedStopIds: new Set(),
            departedStopIds: new Set(),
            maxConfirmedPassedIdx: -1
        };
    }

    const n = currentRouteStops.length;
    const stopDists = currentRouteStops.map(s => {
        const sLat = parseFloat(s.latitude);
        const sLon = parseFloat(s.longitude);
        return (isNaN(sLat) || isNaN(sLon)) ? Infinity : calculateHaversine(busLat, busLon, sLat, sLon);
    });

    const accNum = (accMeters != null && !isNaN(parseFloat(accMeters))) ? parseFloat(accMeters) : null;
    const goodAccuracy = (accNum == null || accNum <= 150);
    const arrivalRadiusKm = goodAccuracy ? Math.max(0.05, Math.min(0.12, ((accNum || 25) * 1.2) / 1000.0)) : 0;
    const approachingRadiusKm = 0.50; // Covers 250m approaching range reliably
    const departureRadiusKm = Math.max(0.15, ((goodAccuracy && accNum != null ? accNum : 40) * 1.5) / 1000.0);

    // Update arrival & confirmed departure state monotonically along the route
    for (let i = 0; i < n; i++) {
        const sid = currentRouteStops[i].id;
        if (goodAccuracy && stopDists[i] <= arrivalRadiusKm) {
            routeProgressState.arrivedStopIds.add(sid);
        } else if (routeProgressState.arrivedStopIds.has(sid)) {
            const movedBeyondShortSegment = (i + 1 < n) && (stopDists[i] > arrivalRadiusKm) && (stopDists[i + 1] < stopDists[i]);
            if (stopDists[i] > departureRadiusKm || movedBeyondShortSegment) {
                routeProgressState.departedStopIds.add(sid);
                if (i > routeProgressState.maxConfirmedPassedIdx) {
                    routeProgressState.maxConfirmedPassedIdx = i;
                }
            }
        }
    }

    if (n === 1) {
        const d0 = stopDists[0];
        const arrived0 = goodAccuracy && d0 <= arrivalRadiusKm;
        return {
            passedIdx: -1,
            approachingIdx: 0,
            targetStop: currentRouteStops[0],
            distKm: d0.toFixed(2),
            stopDists: stopDists,
            routeDistKm: parseFloat(d0.toFixed(2)),
            segmentFraction: arrived0 ? 1 : 0,
            isArrived: arrived0,
            isApproaching: d0 <= approachingRadiusKm && !arrived0,
            goodAccuracy: goodAccuracy,
            stopName: currentRouteStops[0].stopName || currentRouteStops[0].stop_name || 'Bus Stop'
        };
    }

    const searchStartIdx = Math.max(0, routeProgressState.maxConfirmedPassedIdx);

    // 1. Check direct proximity to any non-departed upcoming stop within 500m (prevents zigzag loop jumps)
    let nearestCloseIdx = -1;
    let nearestCloseDist = Infinity;
    for (let i = searchStartIdx; i < n; i++) {
        const sid = currentRouteStops[i].id;
        if (routeProgressState.departedStopIds.has(sid)) continue;
        if (stopDists[i] <= approachingRadiusKm && stopDists[i] < nearestCloseDist) {
            nearestCloseDist = stopDists[i];
            nearestCloseIdx = i;
        }
    }

    // 2. Perpendicular route projection restricted from searchStartIdx forward
    let bestSegmentIdx = searchStartIdx;
    if (bestSegmentIdx >= n - 1) bestSegmentIdx = Math.max(0, n - 2);
    let minPerpDist = Infinity;
    let bestT = 0;

    for (let i = bestSegmentIdx; i < n - 1; i++) {
        const p1 = currentRouteStops[i];
        const p2 = currentRouteStops[i + 1];
        const lat1 = parseFloat(p1.latitude), lon1 = parseFloat(p1.longitude);
        const lat2 = parseFloat(p2.latitude), lon2 = parseFloat(p2.longitude);
        if (isNaN(lat1) || isNaN(lon1) || isNaN(lat2) || isNaN(lon2)) continue;

        const dLat = lat2 - lat1;
        const dLon = lon2 - lon1;
        const lenSq = dLat * dLat + dLon * dLon;
        let t = lenSq > 0 ? ((busLat - lat1) * dLat + (busLon - lon1) * dLon) / lenSq : 0;
        const tClamped = Math.max(0, Math.min(1, t));
        const projLat = lat1 + tClamped * dLat;
        const projLon = lon1 + tClamped * dLon;

        const distToSegment = calculateHaversine(busLat, busLon, projLat, projLon);
        if (distToSegment < minPerpDist) {
            minPerpDist = distToSegment;
            bestSegmentIdx = i;
            bestT = tClamped;
        }
    }

    let passedIdx = bestSegmentIdx - 1;
    let approachingIdx = bestSegmentIdx + 1;
    let segmentFraction = bestT;
    const isFarOffRoute = (minPerpDist > 1.5 && routeProgressState.maxConfirmedPassedIdx < 0);

    const computePairFraction = (prevIdx, nextIdx) => {
        if (prevIdx < 0 || nextIdx <= prevIdx || nextIdx >= n) return 0.5;
        const p1 = currentRouteStops[prevIdx];
        const p2 = currentRouteStops[nextIdx];
        const lat1 = parseFloat(p1.latitude), lon1 = parseFloat(p1.longitude);
        const lat2 = parseFloat(p2.latitude), lon2 = parseFloat(p2.longitude);
        let projFrac = 0.5;
        if (!isNaN(lat1) && !isNaN(lon1) && !isNaN(lat2) && !isNaN(lon2)) {
            const dLat = lat2 - lat1;
            const dLon = lon2 - lon1;
            const lenSq = dLat * dLat + dLon * dLon;
            if (lenSq > 0) {
                projFrac = Math.max(0, Math.min(1, ((busLat - lat1) * dLat + (busLon - lon1) * dLon) / lenSq));
            }
        }
        const dPrev = Number.isFinite(stopDists[prevIdx]) ? stopDists[prevIdx] : 0;
        const dNext = Number.isFinite(stopDists[nextIdx]) ? stopDists[nextIdx] : 0;
        const distFrac = (dPrev + dNext > 0) ? (dPrev / (dPrev + dNext)) : projFrac;
        return Math.max(0.06, Math.min(0.94, (projFrac * 0.6) + (distFrac * 0.4)));
    };

    if (isFarOffRoute) {
        // Bus is currently off the selected route corridor and has not yet confirmed any route stop:
        // do NOT mark earlier stops as passed or pin the bus icon on the terminal stop.
        let nearestIdx = 0;
        for (let i = 1; i < n; i++) {
            if (stopDists[i] < stopDists[nearestIdx]) nearestIdx = i;
        }
        approachingIdx = nearestIdx;
        passedIdx = -1;
        segmentFraction = 0.45;
    } else if (!routeProgressState.arrivedStopIds.has(currentRouteStops[0].id)
            && routeProgressState.maxConfirmedPassedIdx < 0
            && bestSegmentIdx === 0 && bestT <= 0.02 && stopDists[0] > arrivalRadiusKm) {
        // Bus has not reached Stop 1 yet — show it approaching Stop 1 from before the route start
        approachingIdx = 0;
        passedIdx = -1;
        segmentFraction = Math.max(0.05, Math.min(0.9, 1 - (stopDists[0] / Math.max(0.5, stopDists[0] + 0.5))));
    } else if (nearestCloseIdx >= 0) {
        approachingIdx = nearestCloseIdx;
        passedIdx = approachingIdx - 1;
        if (goodAccuracy && stopDists[approachingIdx] <= arrivalRadiusKm) {
            segmentFraction = 1.0;
        } else if (passedIdx >= 0) {
            segmentFraction = computePairFraction(passedIdx, approachingIdx);
        } else {
            segmentFraction = Math.max(0.10, Math.min(0.90, 1 - (stopDists[0] / approachingRadiusKm)));
        }
    } else if (bestSegmentIdx + 1 < n) {
        approachingIdx = bestSegmentIdx + 1;
        passedIdx = (stopDists[bestSegmentIdx] > departureRadiusKm || bestSegmentIdx <= routeProgressState.maxConfirmedPassedIdx)
            ? bestSegmentIdx
            : Math.max(-1, bestSegmentIdx - 1);
        segmentFraction = (passedIdx >= 0) ? computePairFraction(passedIdx, approachingIdx) : Math.max(0.06, Math.min(0.94, bestT));
    }

    // Clamp to valid route bounds
    if (approachingIdx < 0) approachingIdx = 0;
    if (approachingIdx >= n) approachingIdx = n - 1;
    if (passedIdx >= approachingIdx) passedIdx = approachingIdx - 1;

    const targetStop = currentRouteStops[approachingIdx];
    const distToTarget = stopDists[approachingIdx];
    const isArrived = goodAccuracy && distToTarget <= arrivalRadiusKm;
    const isApproaching = !isArrived && (distToTarget <= approachingRadiusKm || approachingIdx >= 0);

    return {
        passedIdx: passedIdx,
        approachingIdx: approachingIdx,
        targetStop: targetStop,
        distKm: distToTarget.toFixed(2),
        stopDists: stopDists,
        routeDistKm: parseFloat((minPerpDist === Infinity ? distToTarget : minPerpDist).toFixed(2)),
        segmentFraction: segmentFraction,
        isArrived: isArrived,
        isApproaching: isApproaching,
        offRoute: isFarOffRoute,
        goodAccuracy: goodAccuracy,
        accMeters: accNum,
        departureRadiusKm: departureRadiusKm,
        stopName: targetStop.stopName || targetStop.stop_name || 'Bus Stop'
    };
}

/**
 * Pixel-perfect alignment of the vertical line, green completed route progress,
 * and live moving bus icon badge centered over the station nodes
 */
function positionMovingBusBadge(passedIdx, approachingIdx, segmentFraction, isOffRoute = false) {
    const list = document.getElementById('timelineStopsList');
    const badge = document.getElementById('movingBusBadge');
    const trackProgress = document.getElementById('transitTrackProgress');
    const trackLine = document.getElementById('transitTrackLine');
    if (!list || !badge || !currentRouteStops || currentRouteStops.length === 0) return;

    const listRect = list.getBoundingClientRect();
    const firstRow = document.getElementById(`timelineRow-${currentRouteStops[0].id}`);
    const lastRow = document.getElementById(`timelineRow-${currentRouteStops[currentRouteStops.length - 1].id}`);
    const firstNode = firstRow ? firstRow.querySelector('.stop-track-node') : null;
    const lastNode = lastRow ? lastRow.querySelector('.stop-track-node') : null;

    if (!firstNode) return;

    const fRect = firstNode.getBoundingClientRect();
    const startY = (fRect.top - listRect.top) + (fRect.height / 2);
    const lineX = (fRect.left - listRect.left) + (fRect.width / 2);

    // Position background route track line from first node to last node
    if (trackLine && lastNode) {
        const lRect = lastNode.getBoundingClientRect();
        const endY = (lRect.top - listRect.top) + (lRect.height / 2);
        trackLine.style.top = `${startY}px`;
        trackLine.style.height = `${Math.max(10, endY - startY)}px`;
        trackLine.style.left = `${lineX - 3}px`; // 6px width centered
    }

    // Calculate badge position interpolated strictly along actual segment progress
    const pRow = (passedIdx >= 0 && passedIdx < currentRouteStops.length)
        ? document.getElementById(`timelineRow-${currentRouteStops[passedIdx].id}`)
        : null;
    const aRow = (approachingIdx >= 0 && approachingIdx < currentRouteStops.length)
        ? document.getElementById(`timelineRow-${currentRouteStops[approachingIdx].id}`)
        : null;
    const pNode = pRow ? pRow.querySelector('.stop-track-node') : null;
    const aNode = aRow ? aRow.querySelector('.stop-track-node') : null;

    let targetY = startY;
    const frac = Math.max(0, Math.min(1, segmentFraction));
    if (pNode && aNode && passedIdx >= 0 && passedIdx !== approachingIdx) {
        const pRect = pNode.getBoundingClientRect();
        const aRect = aNode.getBoundingClientRect();
        const pY = (pRect.top - listRect.top) + (pRect.height / 2);
        const aY = (aRect.top - listRect.top) + (aRect.height / 2);
        targetY = pY + (aY - pY) * frac;
    } else if (aNode && passedIdx < 0) {
        const aRect = aNode.getBoundingClientRect();
        const aY = (aRect.top - listRect.top) + (aRect.height / 2);
        if (approachingIdx === 0) {
            // Bus has not arrived at Stop 1 yet — place cleanly above Stop 1 without sitting on Stop 1 node
            targetY = Math.max(6, aY - Math.round(28 * (1 - frac)));
        } else {
            const prevStop = currentRouteStops[approachingIdx - 1];
            const prevRow = prevStop ? document.getElementById(`timelineRow-${prevStop.id}`) : null;
            const prevNode = prevRow ? prevRow.querySelector('.stop-track-node') : null;
            if (prevNode) {
                const prevRect = prevNode.getBoundingClientRect();
                const prevY = (prevRect.top - listRect.top) + (prevRect.height / 2);
                targetY = prevY + (aY - prevY) * frac;
            } else {
                targetY = Math.max(6, aY - 24);
            }
        }
    } else if (aNode) {
        const aRect = aNode.getBoundingClientRect();
        targetY = (aRect.top - listRect.top) + (aRect.height / 2);
    }

    // Set moving badge position centered over line
    badge.style.display = 'flex';
    badge.style.top = `${targetY - 18}px`; // 36px badge centered
    badge.style.left = `${lineX - 18}px`;

    // Set green completed path only when route progression has actually started from Stop 1
    if (trackProgress) {
        if (isOffRoute || passedIdx < 0) {
            trackProgress.style.display = 'none';
            trackProgress.style.height = '0px';
        } else {
            trackProgress.style.display = 'block';
            trackProgress.style.top = `${startY}px`;
            trackProgress.style.height = `${Math.max(0, targetY - startY)}px`;
            trackProgress.style.left = `${lineX - 3}px`;
        }
    }
}

// Keep badge and vertical line aligned if window is resized
if (typeof window !== 'undefined' && window.addEventListener) {
    window.addEventListener('resize', () => {
        if (lastActiveNextInfo) {
            positionMovingBusBadge(
                lastActiveNextInfo.passedIdx,
                lastActiveNextInfo.approachingIdx,
                lastActiveNextInfo.segmentFraction,
                Boolean(lastActiveNextInfo.offRoute)
            );
        }
    });
}

/**
 * Update Screenshot 1 Timeline Progress & Moving Bus Badge + Sticky Bottom Bar
 */
function updateTransitLiveProgress(busLat, busLon, speedVal, timeAgoText, data, externalIsOffRoute = false, externalOffRouteKm = null) {
    const accMeters = (data && data.location && data.location.accuracy != null && !isNaN(parseFloat(data.location.accuracy)))
        ? parseFloat(data.location.accuracy)
        : null;
    const nextInfo = findNextApproachingStop(busLat, busLon, accMeters);
    if (!nextInfo) return;

    const isOutsideScheduled = Boolean(externalIsOffRoute || nextInfo.offRoute || (nextInfo.routeDistKm != null && nextInfo.routeDistKm > 1.0));
    const offKmVal = externalOffRouteKm != null && Number.isFinite(externalOffRouteKm) ? externalOffRouteKm : (nextInfo.routeDistKm || 0);
    nextInfo.offRoute = isOutsideScheduled;
    lastActiveNextInfo = isOutsideScheduled ? null : nextInfo;

    const barText = document.getElementById('barNextStopText');
    const barTime = document.getElementById('barUpdatedText');
    const realSpeed = (speedVal != null && !isNaN(parseFloat(speedVal))) ? parseFloat(speedVal) : 0;

    if (isOutsideScheduled) {
        if (barText) {
            barText.innerHTML = `<strong style="color: #b45309;"><i class="fa-solid fa-triangle-exclamation me-1"></i>Outside Scheduled Route</strong> (${offKmVal.toFixed(2)} km away)`;
        }
        if (barTime) {
            barTime.innerText = `Actual GPS ${busLat.toFixed(4)}, ${busLon.toFixed(4)} • Updated ${timeAgoText}`;
        }
        drawNextStopSegmentOnModal(null);
        updateActiveNextStopMarkers(null);
        syncReferenceDashboardCards({
            nextStopName: 'Outside Scheduled Route',
            nextStopEta: '--'
        });
        renderRightProgressTimeline(currentRouteStops, null);

        const movingBadge = document.getElementById('movingBusBadge');
        const trackProgress = document.getElementById('transitTrackProgress');
        if (movingBadge) movingBadge.style.display = 'none';
        if (trackProgress) trackProgress.style.display = 'none';

        // Reset stops cleanly so unrelated coordinates never assign a bus to a stop or show fake ETAs
        currentRouteStops.forEach((stop) => {
            const row = document.getElementById(`timelineRow-${stop.id}`);
            const actualArr = document.getElementById(`actualArr-${stop.id}`);
            const actualDep = document.getElementById(`actualDep-${stop.id}`);
            if (!row) return;
            row.classList.remove('stop-passed', 'stop-next', 'stop-upcoming');
            row.classList.add('stop-upcoming');
            const distBadge = row.querySelector('.stop-dist-badge');
            if (distBadge) {
                delete distBadge.dataset.departed;
                distBadge.innerHTML = stop.cumKm != null ? `${stop.cumKm} km (route)` : 'Scheduled stop';
            }
            if (actualArr) {
                actualArr.className = 'stop-time-actual text-muted';
                actualArr.innerText = stop.schedArr || 'Scheduled';
            }
            if (actualDep) {
                actualDep.className = 'stop-time-actual text-muted';
                actualDep.innerText = stop.schedDep || '';
            }
        });
        return;
    }

    const distNum = parseFloat(nextInfo.distKm);
    const distLabel = distNum < 1.0 ? `${Math.round(distNum * 1000)} m` : `${distNum.toFixed(2)} km`;

    if (barText) {
        barText.innerHTML = nextInfo.isArrived
            ? `<strong>Arrived at ${escapeHtml(nextInfo.stopName)}</strong>`
            : `<strong>Approaching ${escapeHtml(nextInfo.stopName)}</strong> (${distLabel} away)`;
    }
    if (barTime) {
        barTime.innerText = `Updated ${timeAgoText} • Speed: ${realSpeed.toFixed(1)} km/h`;
    }

    const speedForEstimate = realSpeed > 5 ? realSpeed : 30;
    const minsAway = nextInfo.isArrived ? 0 : Math.max(1, Math.round((distNum / speedForEstimate) * 60));

    const nextTargetStop = currentRouteStops[nextInfo.approachingIdx] || null;
    if (nextTargetStop) {
        updateActiveNextStopMarkers(nextTargetStop.id);
        updateNextStopRoadSegment(busLat, busLon, nextTargetStop);
    }
    syncReferenceDashboardCards({
        nextStopName: nextInfo.stopName || '--',
        nextStopEta: nextInfo.isArrived ? 'Arrived' : `${minsAway} min`
    });
    const rpStates = currentRouteStops.map((stop, idx) => {
        const isDep = routeProgressState.departedStopIds.has(stop.id)
            || (nextInfo.passedIdx >= 0 && idx <= nextInfo.passedIdx && nextInfo.stopDists[idx] > nextInfo.departureRadiusKm);
        if (isDep && idx < nextInfo.approachingIdx) return 'passed';
        if (idx === nextInfo.approachingIdx) return 'current';
        return 'upcoming';
    });
    renderRightProgressTimeline(currentRouteStops, rpStates);

    // Precompute remaining route distances from the bus's current GPS position to all stops >= approachingIdx
    let remainingCumKm = distNum;
    const remainingKmByIdx = {};
    remainingKmByIdx[nextInfo.approachingIdx] = distNum;
    for (let i = nextInfo.approachingIdx + 1; i < currentRouteStops.length; i++) {
        const prev = currentRouteStops[i - 1];
        const curr = currentRouteStops[i];
        const segD = calculateHaversine(
            parseFloat(prev.latitude), parseFloat(prev.longitude),
            parseFloat(curr.latitude), parseFloat(curr.longitude)
        );
        remainingCumKm += segD;
        remainingKmByIdx[i] = remainingCumKm;
    }

    // 2. Update every stop row using live progression & distance remaining from driver GPS (never starting-point cumKm!)
    currentRouteStops.forEach((stop, idx) => {
        const row = document.getElementById(`timelineRow-${stop.id}`);
        const actualArr = document.getElementById(`actualArr-${stop.id}`);
        const actualDep = document.getElementById(`actualDep-${stop.id}`);
        if (!row) return;

        row.classList.remove('stop-passed', 'stop-next', 'stop-upcoming');
        const distBadge = row.querySelector('.stop-dist-badge');
        if (distBadge) delete distBadge.dataset.departed;

        const isConfirmedDeparted = !nextInfo.offRoute && (
            routeProgressState.departedStopIds.has(stop.id)
            || (nextInfo.passedIdx >= 0 && idx <= nextInfo.passedIdx && nextInfo.stopDists[idx] > nextInfo.departureRadiusKm)
        );
        const isConfirmedArrived = nextInfo.goodAccuracy
            && (idx === nextInfo.approachingIdx ? nextInfo.isArrived : false);

        if (isConfirmedDeparted && idx < nextInfo.approachingIdx) {
            row.classList.add('stop-passed');
            if (actualArr) {
                actualArr.className = 'stop-time-actual text-success fw-bold';
                actualArr.innerHTML = `<i class="fa-solid fa-check small me-1"></i>Passed`;
            }
            if (actualDep) {
                actualDep.className = 'stop-time-actual text-success fw-bold';
                actualDep.innerHTML = `<span class="badge bg-success-subtle text-success border border-success-subtle px-1 py-0.5">Departed</span>`;
            }
            if (distBadge) {
                distBadge.dataset.departed = '1';
                distBadge.innerHTML = `<i class="fa-solid fa-check-double small text-success me-1"></i>Departed`;
            }
        } else if (idx === nextInfo.approachingIdx) {
            row.classList.add('stop-next');
            const etaClockNext = formatTime12h(new Date(), minsAway);
            const depClockNext = formatTime12h(new Date(), minsAway + 1);
            if (actualArr) {
                actualArr.className = 'stop-time-actual on-time';
                if (isConfirmedArrived) {
                    actualArr.innerHTML = `<span class="badge bg-success text-white px-2 py-0.5 shadow-sm"><i class="fa-solid fa-location-dot small me-1"></i> Arrived (${formatTime12h(new Date(), 0)})</span>`;
                } else {
                    const statusPrefix = !nextInfo.goodAccuracy ? 'Near (Coarse GPS)' : (distNum <= 0.50 ? 'Approaching' : 'Next');
                    actualArr.innerHTML = `<span class="badge bg-primary text-white px-2 py-0.5 shadow-sm"><i class="fa-solid fa-bus small me-1"></i> ${statusPrefix} · ${etaClockNext} (~${minsAway}m)</span>`;
                }
            }
            if (actualDep) {
                actualDep.className = 'stop-time-actual on-time';
                actualDep.innerHTML = `<span class="text-primary fw-bold">${isConfirmedArrived ? 'At Stop' : `Est ${depClockNext}`}</span>`;
            }
            if (distBadge) {
                distBadge.innerHTML = isConfirmedArrived
                    ? `<i class="fa-solid fa-location-dot small text-success me-1"></i>Arrived`
                    : (distNum < 1.0
                        ? `<i class="fa-solid fa-location-arrow small text-primary me-1"></i>${Math.round(distNum * 1000)} m away (${distNum.toFixed(2)} km)`
                        : `<i class="fa-solid fa-location-arrow small text-primary me-1"></i>${distNum.toFixed(2)} km remaining`);
            }
        } else {
            row.classList.add('stop-upcoming');
            const directKm = nextInfo.stopDists[idx];
            const remKm = remainingKmByIdx[idx] != null ? remainingKmByIdx[idx] : directKm;
            const remMins = Number.isFinite(remKm) ? Math.max(1, Math.round((remKm / speedForEstimate) * 60)) : null;
            const remArrClock = remMins != null ? formatTime12h(new Date(), remMins) : null;
            const remDepClock = remMins != null ? formatTime12h(new Date(), remMins + 1) : null;
            if (actualArr) {
                actualArr.className = 'stop-time-actual text-primary fw-semibold';
                actualArr.innerHTML = remArrClock ? `${remArrClock} <small class="text-muted">(~${remMins}m)</small>` : (stop.schedArr || 'Scheduled');
            }
            if (actualDep) {
                actualDep.className = 'stop-time-actual text-muted';
                actualDep.innerHTML = remDepClock ? remDepClock : (stop.schedDep || '');
            }
            if (distBadge) {
                if (Number.isFinite(remKm)) {
                    distBadge.innerHTML = remKm < 1.0
                        ? `${Math.round(remKm * 1000)} m remaining (${remKm.toFixed(2)} km)`
                        : `${remKm.toFixed(2)} km remaining`;
                }
            }
        }
    });

    // 3. Position the Live Moving Bus Badge along the vertical line (allowing passedIdx === -1 before Stop 1 / off-route)
    positionMovingBusBadge(nextInfo.passedIdx, nextInfo.approachingIdx, nextInfo.segmentFraction, Boolean(nextInfo.offRoute));
}

/**
 * Update Screenshot 2 Callout Popup over the Bus Marker
 */
function updateBusMarkerPopup(data, lat, lon, timeAgoText, speedVal) {
    if (!busMarker) return;

    const dispBusNum = document.getElementById('dispBusNumber');
    const dispBName = document.getElementById('dispBusName');
    const tripData = (data && data.trip) ? data.trip : null;
    const routeObj = (window.ALL_ROUTES && currentRouteId) ? window.ALL_ROUTES.find(r => r.id === currentRouteId) : null;

    const busNumber = (tripData && (tripData.bus_number || tripData.busNumber))
        || (routeObj && routeObj.assignedBusNumber)
        || (dispBusNum && dispBusNum.innerText !== '--' ? dispBusNum.innerText : 'PESITM Bus');
    const busName = (tripData && (tripData.bus_name || tripData.busName))
        || (routeObj && routeObj.assignedBusName)
        || (dispBName && dispBName.innerText !== '--' ? dispBName.innerText : 'College Express');

    const locObj = (data && (data.location || data.bus_location)) || {};
    const nextInfo = findNextApproachingStop(lat, lon);
    const devKm = locObj.off_route_km != null ? Number(locObj.off_route_km) : (nextInfo ? nextInfo.routeDistKm : 0);
    const devStatus = locObj.route_deviation_status || 'ON_ROUTE';
    const isRerouted = Boolean(locObj.is_rerouted) || devStatus === 'REROUTED';
    const isRoutingUnavail = Boolean(locObj.routing_unavailable) || devStatus === 'ROUTING_UNAVAILABLE';
    const isOutside = Boolean(locObj.outside_scheduled_route || locObj.off_route) || (locObj.route_matched === false) || isRerouted || isRoutingUnavail;
    const distText = isRerouted
        ? `Rerouted to ${locObj.next_stop_name || (nextInfo ? nextInfo.stopName : 'Next Stop')}`
        : isRoutingUnavail
            ? `Route Diverted (~${Number(devKm).toFixed(2)} km off planned path)`
            : isOutside
                ? `Outside Scheduled Route (~${Number(devKm).toFixed(2)} km away)`
                : (nextInfo ? `${nextInfo.distKm} km to ${nextInfo.stopName}` : 'In Transit');
    const isDelayed = isOutside;
    const delayStatus = isRerouted
        ? `Rerouted (v${locObj.route_version || 1})`
        : isRoutingUnavail
            ? 'Diverted · ETA Unavailable'
            : (isOutside ? 'Outside Scheduled Route' : 'On Scheduled Route');
    const resolver = window.LocationLabelResolver;
    const locKey = resolver ? resolver.makeKey(lat, lon) : `${lat.toFixed(4)},${lon.toFixed(4)}`;
    const cachedGeo = resolver ? resolver.getCached(lat, lon) : null;

    const buildPopupHtml = (geo) => {
        const addrLine = (geo && geo.full_address)
            ? `<div style="font-size: 11.5px; color: #334155; margin: 4px 0; max-width: 240px; line-height: 1.3;"><i class="fa-solid fa-location-dot" style="color: #dc2626; margin-right: 4px;"></i>${escapeHtml(geo.full_address)}</div>`
            : `<div style="font-size: 11.5px; color: #64748b; margin: 4px 0;">GPS: ${lat.toFixed(5)}, ${lon.toFixed(5)}</div>`;
        return `
        <div class="train-style-popup">
            <div class="popup-bus-title">${escapeHtml(busNumber)}: ${escapeHtml(busName)}</div>
            <div class="popup-bus-dist">${escapeHtml(distText)}</div>
            ${addrLine}
            <div class="popup-bus-status ${isDelayed ? 'delayed' : 'no-delay'}">${delayStatus}</div>
            <a href="https://www.google.com/maps/search/?api=1&query=${lat},${lon}" target="_blank" class="popup-gmaps-link">
                <svg viewBox="0 0 48 48" width="16" height="16" style="flex-shrink:0;">
                    <path fill="#4885ed" d="M24 4c-7.73 0-14 6.27-14 14 0 10.5 14 26 14 26s14-15.5 14-26c0-7.73-6.27-14-14-14zm0 19c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5z"/>
                    <path fill="#34a853" d="M24 23c-2.76 0-5-2.24-5-5 0-.58.11-1.13.29-1.64L14.7 11.77C12.38 14.12 11 17.37 11 21c0 6.84 5.34 14.93 13 22.86V23z"/>
                    <path fill="#fbbc05" d="M24 4v9c1.38 0 2.63.56 3.54 1.46l4.59-4.59C30.28 8.04 27.29 7 24 4z"/>
                    <path fill="#ea4335" d="M24 4c-3.29 0-6.28 1.04-8.13 2.87l4.59 4.59C21.37 10.56 22.62 10 24 10V4z"/>
                </svg>
                View in Google Maps
            </a>
        </div>
    `;
    };

    busMarker.__transitxBuildPopup = buildPopupHtml;
    if (!busMarker.__transitxPopupOpenBound) {
        busMarker.__transitxPopupOpenBound = true;
        busMarker.on('popupopen', () => {
            const builder = busMarker.__transitxBuildPopup;
            if (builder) {
                const cGeo = resolver ? resolver.getCached(busMarker.getLatLng().lat, busMarker.getLatLng().lng) : null;
                busMarker.setPopupContent(builder(cGeo));
            }
        });
    }
    if (busMarker.isPopupOpen && busMarker.isPopupOpen()) {
        busMarker.setPopupContent(buildPopupHtml(cachedGeo));
    }
    if (resolver && !cachedGeo && locKey) {
        resolver.resolve(lat, lon).then((geo) => {
            if (!geo || !busMarker) return;
            const ll = busMarker.getLatLng();
            if (ll && resolver.makeKey(ll.lat, ll.lng) === locKey && busMarker.isPopupOpen && busMarker.isPopupOpen() && busMarker.__transitxBuildPopup) {
                busMarker.setPopupContent(busMarker.__transitxBuildPopup(geo));
            }
        });
    }
}

/**
 * 1-Click quick set destination alarm from any stop row in Timeline
 */
function quickSetAlarmForStop(stopId) {
    const alarmSelect = document.getElementById('alarmStopSelect');
    if (alarmSelect) {
        alarmSelect.value = stopId;
    }
    const alarmCard = document.getElementById('destinationAlarmCard');
    if (alarmCard) {
        alarmCard.scrollIntoView({ behavior: 'smooth', block: 'center' });
        alarmCard.classList.add('alarm-armed');
        setTimeout(() => {
            if (!destinationAlarm.active) alarmCard.classList.remove('alarm-armed');
        }, 1500);
    }
}

// Boot only after ALL top-level let/const declarations in this file are initialized
if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bootStudentDashboard);
} else {
    bootStudentDashboard();
}

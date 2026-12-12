/**
 * TRANSITX-Real-Time bus Tracking and ETA System
 * Driver Console - Actual Phone GPS Telemetry Broadcasting Script
 */

let watchId = null;
let fallbackTimer = null;
let retryTimer = null;
let pointsSentCount = 0;
let lastSentTime = 0;
let lastSentFixTimestampMs = 0;
let lastSentAccuracy = null;
let hasReceivedFix = false;
const SEND_INTERVAL_MS = 2000;
// Browser geolocation accuracy is a radius in metres.
// Warn above 100m (weak indoor signal), and align hard rejection at 150m with DriverController.java.
const WARN_ACCURACY_METERS = 100;
const MAX_BROADCAST_ACCURACY_METERS = 150;
const MAX_FIX_AGE_MS = 30000;
let pendingGpsQueue = [];
let isFlushingQueue = false;
let broadcastHeartbeatTimer = null;
let lastHardwareFix = null;
let lastCallbackReceivedMs = 0;
let isPollPositionInFlight = false;
let isSendingLocation = false;
let latestQueuedForSend = null;
let wakeLockSentinel = null;
let driverBooted = false;

let mirrorPollTimer = null;
let mirrorUnsubscribe = null;

function bootDriverGpsModule() {
    if (driverBooted) return;
    driverBooted = true;

    if (window.FirebaseGpsSync) {
        window.FirebaseGpsSync.init().then(res => {
            if (res.ready) {
                updateFirebaseSyncIndicator('Firebase Cloud Sync Ready', true);
            } else {
                updateFirebaseSyncIndicator('Live Server Stream Active (Firebase not configured)', false);
            }
        });
    }

    // Strict Single Active Driver GPS Source:
    // - Only the device/session that started the active trip calls watchPosition() and uploads GPS.
    // - Duplicate logins on other devices enter Read-Only Mirror Mode retrieving GPS from backend.
    // - When no trip is active, telemetry stands by cleanly until Start Trip is clicked.
    if (window.ACTIVE_TRIP) {
        if (window.IS_BROADCASTER_OWNER !== false) {
            acquireDriverWakeLock();
            startGeolocationTracking();
        } else {
            startDriverMirrorMode(window.ACTIVE_TRIP.busId || window.ACTIVE_TRIP.bus_id);
        }
    }
}

if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bootDriverGpsModule);
} else {
    bootDriverGpsModule();
}

document.addEventListener('visibilitychange', () => {
    if (!document.hidden && window.ACTIVE_TRIP && window.IS_BROADCASTER_OWNER !== false) {
        acquireDriverWakeLock();
        if (watchId === null) {
            startGeolocationTracking();
        }
    }
});

window.addEventListener('beforeunload', () => {
    releaseDriverWakeLock();
});

function updateWakeLockStatusUi(active, message) {
    const el = document.getElementById('wakeLockStatusText');
    if (!el) return;
    if (active) {
        el.className = 'small text-success fw-semibold mt-1';
        el.innerHTML = `<i class="fa-solid fa-sun me-1"></i>${message || 'Screen Wake Lock active — keep this page open with screen ON while driving.'}`;
    } else {
        el.className = 'small text-warning fw-semibold mt-1';
        el.innerHTML = `<i class="fa-solid fa-mobile-screen me-1"></i>${message || 'Keep this page open with the screen ON while driving so GPS broadcasts continuously.'}`;
    }
}

async function acquireDriverWakeLock() {
    if (!window.ACTIVE_TRIP || window.IS_BROADCASTER_OWNER === false) return;
    if (!('wakeLock' in navigator) || typeof navigator.wakeLock.request !== 'function') {
        updateWakeLockStatusUi(false, 'Screen Wake Lock unavailable on this browser — keep this page open and screen ON while driving.');
        return;
    }
    if (wakeLockSentinel && !wakeLockSentinel.released) {
        updateWakeLockStatusUi(true);
        return;
    }
    try {
        wakeLockSentinel = await navigator.wakeLock.request('screen');
        updateWakeLockStatusUi(true, 'Screen Wake Lock active — keep this page open with screen ON while driving.');
        wakeLockSentinel.addEventListener('release', () => {
            if (window.ACTIVE_TRIP && window.IS_BROADCASTER_OWNER !== false && !document.hidden) {
                updateWakeLockStatusUi(false, 'Wake Lock released — keep this page open with screen ON.');
            }
        });
    } catch (err) {
        updateWakeLockStatusUi(false, 'Could not lock screen automatically — keep this page open with screen ON while driving.');
    }
}

async function releaseDriverWakeLock() {
    if (wakeLockSentinel) {
        try {
            await wakeLockSentinel.release();
        } catch (e) {}
        wakeLockSentinel = null;
    }
}

function updateDriverAddressDisplay(lat, lon) {
    const shortEl = document.getElementById('dispDriverShortLoc');
    const fullEl = document.getElementById('dispDriverFullAddr');
    const stopEl = document.getElementById('dispDriverNearestStop');
    const cardEl = document.getElementById('driverAddressCard');
    if (!shortEl || !fullEl) return;

    const resolver = window.LocationLabelResolver;
    const locKey = resolver ? resolver.makeKey(lat, lon) : `${lat.toFixed(4)},${lon.toFixed(4)}`;
    if (cardEl && cardEl.dataset.locKey === locKey && cardEl.dataset.resolved === 'true') {
        return;
    }
    if (cardEl) {
        cardEl.dataset.locKey = locKey || '';
        cardEl.dataset.resolved = 'false';
    }

    const applyGeo = (geo) => {
        if (!geo) return;
        shortEl.innerText = geo.short_name || `${lat.toFixed(5)}, ${lon.toFixed(5)}`;
        fullEl.innerText = geo.full_address || `${lat.toFixed(6)}, ${lon.toFixed(6)}`;
        if (stopEl) {
            if (geo.nearest_stop_label) {
                stopEl.style.display = 'block';
                stopEl.innerHTML = `<i class="fa-solid fa-signs-post me-1"></i>${resolver ? resolver.escapeHtml(geo.nearest_stop_label) : geo.nearest_stop_label}`;
            } else {
                stopEl.style.display = 'none';
            }
        }
        if (cardEl) cardEl.dataset.resolved = 'true';
    };

    const cached = resolver ? resolver.getCached(lat, lon) : null;
    if (cached) {
        applyGeo(cached);
        return;
    }

    shortEl.innerText = 'Resolving street & area...';
    fullEl.innerText = `Coordinates: ${lat.toFixed(5)}, ${lon.toFixed(5)}`;
    if (resolver && locKey) {
        resolver.resolve(lat, lon).then((geo) => {
            if (!geo || (cardEl && cardEl.dataset.locKey !== locKey)) return;
            applyGeo(geo);
        });
    }
}

function startDriverMirrorMode(busId) {
    stopGeolocationTracking();
    const badge = document.getElementById('gpsConnectionStatus');
    const logEl = document.getElementById('gpsStatusMessage');
    if (badge) {
        badge.removeAttribute('data-i18n');
        badge.className = 'badge badge-warning';
        badge.innerText = 'Mirror Mode (Read-Only)';
    }
    if (logEl) {
        logEl.removeAttribute('data-i18n');
        logEl.innerText = 'Another device is the authorized GPS broadcaster. Retrieving live bus GPS from server...';
    }
    if (!busId) return;

    const applyMirrorLoc = (loc) => {
        if (!loc || loc.latitude == null || loc.longitude == null) return;
        const lat = parseFloat(loc.latitude);
        const lon = parseFloat(loc.longitude);
        const acc = loc.accuracy != null && !isNaN(parseFloat(loc.accuracy)) ? Math.round(parseFloat(loc.accuracy)) : null;
        const spd = loc.speed != null && !isNaN(parseFloat(loc.speed)) ? parseFloat(loc.speed).toFixed(1) : '0.0';
        const tAgo = loc.time_ago || loc.timeAgo || new Date().toLocaleTimeString();

        const latEl = document.getElementById('dispGpsLat');
        const lonEl = document.getElementById('dispGpsLon');
        const spdEl = document.getElementById('dispGpsSpeed');
        const accEl = document.getElementById('dispGpsAccuracy');
        const lastEl = document.getElementById('dispGpsLastUpdated');
        if (latEl) latEl.innerText = lat.toFixed(6);
        if (lonEl) lonEl.innerText = lon.toFixed(6);
        if (spdEl) spdEl.innerHTML = `${spd} <small>km/h</small>`;
        if (accEl) accEl.innerHTML = acc != null ? `&plusmn; ${acc} <small>m (Mirrored)</small>` : '&plusmn; -- <small>m</small>';
        if (lastEl) lastEl.innerText = `Server Sync: ${tAgo}`;
        updateDriverAddressDisplay(lat, lon);
        if (logEl) {
            const cached = window.LocationLabelResolver ? window.LocationLabelResolver.getCached(lat, lon) : null;
            const placeTag = (cached && cached.short_name) ? `${cached.short_name} — ` : '';
            logEl.innerText = `[Mirror Read-Only] ${placeTag}GPS: ${lat.toFixed(6)}, ${lon.toFixed(6)} (±${acc ?? '--'}m, ${spd} km/h)`;
        }
    };

    if (window.FirebaseGpsSync && !mirrorUnsubscribe) {
        window.FirebaseGpsSync.subscribeBus(busId, (locData) => {
            if (locData && locData.trip_ended) {
                window.location.reload();
                return;
            }
            applyMirrorLoc(locData);
        }).then(unsub => { mirrorUnsubscribe = unsub; });
    }

    const fetchMirror = async () => {
        try {
            const resp = await fetch(`/api/buses/${busId}/location`, { cache: 'no-store' });
            const data = await resp.json();
            if (data && data.location_available && (data.location || data.bus_location)) {
                applyMirrorLoc(data.location || data.bus_location);
            } else if (data && data.bus && !data.bus.is_active_trip) {
                window.location.reload();
            }
        } catch (e) {}
    };
    fetchMirror();
    if (!mirrorPollTimer) mirrorPollTimer = setInterval(fetchMirror, 2000);
}

function updateFirebaseSyncIndicator(text, ok) {
    const el = document.getElementById('firebaseSyncStatus');
    if (!el) return;
    if (ok) {
        el.className = 'small mt-2 text-success font-semibold';
        el.innerHTML = `<i class="fa-solid fa-cloud-arrow-up"></i> ${text}`;
    } else {
        el.className = 'small mt-2 text-info font-semibold';
        el.innerHTML = `<i class="fa-solid fa-tower-broadcast"></i> ${text}`;
    }
}

async function handleStartTrip(event) {
    if (event) event.preventDefault();
    alert('Manual bus and route selection is disabled. Only your Admin-assigned bus and route can be started.');
    return;
}

async function handleStopTrip(tripId) {
    const confirmPrompt = typeof t === 'function' ? t('confirm_stop_trip') : 'Are you sure you want to stop this trip? This will end GPS broadcasting for this journey.';
    if (!confirm(confirmPrompt)) {
        return;
    }

    stopGeolocationTracking();
    releaseDriverWakeLock();

    try {
        const response = await fetch('/driver/stop-trip', {
            method: 'POST',
            credentials: 'same-origin',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ trip_id: tripId })
        });

        const data = await response.json().catch(() => ({}));

        if (response.status === 401) {
            alert('Your driver session expired or the server was restarted. Please sign in again, then click End Trip.');
            window.location.href = window.location.pathname.startsWith('/school-pu')
                ? '/school-pu/login?role=driver'
                : '/login?role=driver';
            return;
        }

        const activeBusId = window.ACTIVE_TRIP ? (window.ACTIVE_TRIP.busId || window.ACTIVE_TRIP.bus_id) : null;
        if (response.ok && data.success) {
            if (activeBusId && window.FirebaseGpsSync && typeof window.FirebaseGpsSync.clearBusLocation === 'function') {
                await window.FirebaseGpsSync.clearBusLocation(activeBusId);
            }
            alert(data.message);
            window.location.reload();
        } else {
            alert('Error: ' + (data.error || 'Failed to stop trip.'));
        }
    } catch (err) {
        console.error('[Stop Trip Error]:', err);
        alert(typeof t === 'function' ? t('alert_stop_failure') : 'Network failure while stopping trip.');
    }
}

function clearGpsTimers() {
    if (fallbackTimer) { clearTimeout(fallbackTimer); fallbackTimer = null; }
    if (retryTimer) { clearTimeout(retryTimer); retryTimer = null; }
    if (broadcastHeartbeatTimer) { clearInterval(broadcastHeartbeatTimer); broadcastHeartbeatTimer = null; }
}

/**
 * Active 2-second driver telemetry check:
 * Prompts high-accuracy geolocation (maximumAge: 0) if watchPosition has paused,
 * and sends only genuinely new fixes using their original GPS fixTimestampMs.
 */
function runDriver2sBroadcastTick() {
    if (!window.ACTIVE_TRIP || window.IS_BROADCASTER_OWNER === false) {
        if (broadcastHeartbeatTimer) {
            clearInterval(broadcastHeartbeatTimer);
            broadcastHeartbeatTimer = null;
        }
        return;
    }

    const now = Date.now();
    if ('geolocation' in navigator && !isPollPositionInFlight && (now - lastCallbackReceivedMs >= 1800)) {
        isPollPositionInFlight = true;
        navigator.geolocation.getCurrentPosition(
            (pos) => {
                isPollPositionInFlight = false;
                onLocationSuccess(pos, false);
            },
            () => {
                isPollPositionInFlight = false;
            },
            { enableHighAccuracy: true, maximumAge: 0, timeout: 4500 }
        );
    }

    if ((now - lastSentTime) >= (SEND_INTERVAL_MS - 100) && lastHardwareFix) {
        const fixAge = now - lastHardwareFix.fixTimestampMs;
        if (fixAge <= MAX_FIX_AGE_MS && lastHardwareFix.fixTimestampMs > lastSentFixTimestampMs) {
            lastSentTime = now;
            lastSentFixTimestampMs = lastHardwareFix.fixTimestampMs;
            lastSentAccuracy = lastHardwareFix.accuracy;
            const fix = lastHardwareFix;
            sendLocationToBackend(fix.lat, fix.lon, fix.accuracy, fix.speedNum, fix.heading, fix.fixTimestampMs);
        } else if (fixAge > 15000 && hasReceivedFix && !isPollPositionInFlight) {
            const ageSec = Math.round(fixAge / 1000);
            const logEl = document.getElementById('gpsStatusMessage');
            if (logEl) {
                logEl.innerText = `Waiting for a fresh phone GPS fix (last hardware fix was ${ageSec}s ago)...`;
            }
        }
    }
}

/**
 * Start Continuous High-Accuracy Device GPS Tracking + 2s Active Broadcast Heartbeat
 */
function startGeolocationTracking() {
    if (!('geolocation' in navigator)) {
        displayGpsError(typeof t === 'function' ? t('gps_not_supported') : 'Geolocation API is not supported by your browser or smartphone.');
        return;
    }
    if (!window.isSecureContext && window.location.hostname !== 'localhost' && window.location.hostname !== '127.0.0.1') {
        displayGpsError('Browser blocked GPS because this page is not loaded over HTTPS. Open the HTTPS tunnel URL on your phone.');
        return;
    }

    stopGeolocationTracking();
    hasReceivedFix = false;
    lastHardwareFix = null;
    lastCallbackReceivedMs = 0;
    lastSentFixTimestampMs = 0;

    const badge = document.getElementById('gpsConnectionStatus');
    if (badge) {
        badge.removeAttribute('data-i18n');
        badge.className = 'badge badge-primary';
        badge.innerText = typeof t === 'function' ? t('disp_status_acquiring') : 'Acquiring GPS Fix...';
    }

    const highAccuracyOpts = {
        enableHighAccuracy: true,
        maximumAge: 0,
        timeout: 15000
    };

    watchId = navigator.geolocation.watchPosition(
        (pos) => onLocationSuccess(pos, false),
        onLocationError,
        highAccuracyOpts
    );

    if (window.ACTIVE_TRIP && window.IS_BROADCASTER_OWNER !== false) {
        broadcastHeartbeatTimer = setInterval(runDriver2sBroadcastTick, SEND_INTERVAL_MS);
    }

    // Re-request a fresh high-accuracy fix if initial watchPosition callback takes > 4s
    fallbackTimer = setTimeout(() => {
        if (!hasReceivedFix) {
            navigator.geolocation.getCurrentPosition(
                (pos) => onLocationSuccess(pos, true),
                (err) => displayGpsError(`Waiting for accurate phone GPS: ${err.message || 'GPS fix not available yet'}`, true),
                { enableHighAccuracy: true, maximumAge: 0, timeout: 15000 }
            );
        }
    }, 4000);
}

function stopGeolocationTracking() {
    clearGpsTimers();
    isPollPositionInFlight = false;
    lastHardwareFix = null;
    latestQueuedForSend = null;
    if (watchId !== null) {
        navigator.geolocation.clearWatch(watchId);
        watchId = null;
    }
}

function onLocationSuccess(position, forceSend = false) {
    if (!position || !position.coords) return;
    const lat = position.coords.latitude;
    const lon = position.coords.longitude;
    if (lat == null || lon == null || isNaN(lat) || isNaN(lon)) return;
    if (Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001) {
        displayGpsError('Rejected invalid (0, 0) GPS coordinate fix. Waiting for valid satellite/network fix...');
        return;
    }

    const fixTimestampMs = (typeof position.timestamp === 'number' && position.timestamp > 0)
        ? position.timestamp
        : Date.now();
    const fixAgeMs = Date.now() - fixTimestampMs;
    if (fixAgeMs < -30000) {
        displayGpsError('Phone GPS returned a future-dated fix. Check the phone date/time settings and retry.', true);
        return;
    }
    if (fixAgeMs > 30000) {
        const ageSec = Math.round(fixAgeMs / 1000);
        displayGpsError(`Rejected stale cached GPS fix (${ageSec}s old). Waiting for a fresh phone GPS fix...`, true);
        if ('geolocation' in navigator) {
            navigator.geolocation.getCurrentPosition(
                (freshPos) => onLocationSuccess(freshPos, true),
                () => {},
                { enableHighAccuracy: true, maximumAge: 0, timeout: 20000 }
            );
        }
        return;
    }

    const accuracy = position.coords.accuracy != null && Number.isFinite(Number(position.coords.accuracy))
        ? Number(position.coords.accuracy) : null;
    const roundedAccuracy = accuracy != null ? Math.round(accuracy) : null;
    if (accuracy == null || accuracy > MAX_BROADCAST_ACCURACY_METERS) {
        hasReceivedFix = false;
        lastHardwareFix = null;
        const shownAccuracy = roundedAccuracy == null ? 'unknown' : `±${roundedAccuracy}m`;
        displayGpsError(`Phone location is too imprecise (${shownAccuracy}). Live bus position was NOT updated. Move outdoors or near a clear window, enable Precise Location, and wait for accuracy within ${MAX_BROADCAST_ACCURACY_METERS}m.`, true);
        return;
    }

    hasReceivedFix = true;
    if (fallbackTimer) { clearTimeout(fallbackTimer); fallbackTimer = null; }
    if (retryTimer) { clearTimeout(retryTimer); retryTimer = null; }
    lastCallbackReceivedMs = Date.now();
    
    const rawSpeed = position.coords.speed;
    const speedKmh = (rawSpeed !== null && !isNaN(rawSpeed) && rawSpeed > 0) ? (rawSpeed * 3.6).toFixed(1) : '0.0';
    const heading = (position.coords.heading != null && !isNaN(position.coords.heading)) ? position.coords.heading : 0.0;
    const fixTimeStr = new Date(fixTimestampMs).toLocaleTimeString();

    lastHardwareFix = {
        lat,
        lon,
        accuracy,
        speedNum: parseFloat(speedKmh),
        heading,
        fixTimestampMs,
        receivedAtMs: Date.now()
    };

    // Update UI coordinates cleanly on driver device
    const latEl = document.getElementById('dispGpsLat');
    const lonEl = document.getElementById('dispGpsLon');
    const spdEl = document.getElementById('dispGpsSpeed');
    const accEl = document.getElementById('dispGpsAccuracy');
    const lastUpdEl = document.getElementById('dispGpsLastUpdated');
    if (latEl) latEl.innerText = lat.toFixed(6);
    if (lonEl) lonEl.innerText = lon.toFixed(6);
    if (spdEl) spdEl.innerHTML = `${speedKmh} <small>km/h</small>`;
    if (lastUpdEl && !window.ACTIVE_TRIP) lastUpdEl.innerText = `Device Fix: ${fixTimeStr}`;
    updateDriverAddressDisplay(lat, lon);
    if (accEl) {
        if (roundedAccuracy != null) {
            const qualityTag = accuracy <= 30 ? 'High GPS' : (accuracy <= WARN_ACCURACY_METERS ? 'Usable GPS' : 'Weak GPS');
            accEl.innerHTML = `&plusmn; ${roundedAccuracy} <small>m (${qualityTag})</small>`;
        } else {
            accEl.innerHTML = `&plusmn; -- <small>m</small>`;
        }
    }

    if (accuracy != null && accuracy > WARN_ACCURACY_METERS) {
        displayGpsError(`Weak GPS accuracy (±${roundedAccuracy}m) — broadcasting live position, keep device near window/outdoors for tighter tracking.`, true);
    } else {
        const errBox = document.getElementById('driverGpsError');
        if (errBox) errBox.style.display = 'none';
    }

    const badge = document.getElementById('gpsConnectionStatus');
    const log = document.getElementById('gpsStatusMessage');
    if (!window.ACTIVE_TRIP) {
        if (badge) {
            badge.removeAttribute('data-i18n');
            badge.className = 'badge badge-info';
            badge.innerText = 'GPS Locked (Standby)';
        }
        if (log) {
            log.removeAttribute('data-i18n');
            log.innerText = `Device GPS ready (${lat.toFixed(6)}, ${lon.toFixed(6)}, ±${roundedAccuracy ?? '--'}m). Click Start Trip to broadcast live.`;
        }
        return;
    }

    if (badge) {
        badge.removeAttribute('data-i18n');
        badge.className = (accuracy != null && accuracy > WARN_ACCURACY_METERS) ? 'badge badge-warning pulse-badge' : 'badge badge-success pulse-badge';
        badge.innerText = (accuracy != null && accuracy > WARN_ACCURACY_METERS)
            ? 'Signal Weak (GPS)'
            : (typeof t === 'function' ? t('disp_status_transmitting') : 'Transmitting GPS');
    }

    // Send immediately on first fix or if accuracy improved markedly (>20m better), otherwise throttle every 2s
    const now = Date.now();
    const accuracyImproved = (accuracy != null && lastSentAccuracy != null && (lastSentAccuracy - accuracy) >= 20);
    if ((forceSend || lastSentTime === 0 || accuracyImproved || (now - lastSentTime >= (SEND_INTERVAL_MS - 100)))
            && fixTimestampMs >= lastSentFixTimestampMs) {
        lastSentTime = now;
        lastSentFixTimestampMs = fixTimestampMs;
        lastSentAccuracy = accuracy;
        sendLocationToBackend(lat, lon, accuracy, parseFloat(speedKmh), heading, fixTimestampMs);
    }
}

function onLocationError(error) {
    let errorMsg = '';
    let shouldAutoRetry = false;

    switch (error.code) {
        case error.PERMISSION_DENIED:
            lastHardwareFix = null;
            errorMsg = typeof t === 'function' ? t('gps_permission_denied') : 'Location permission was denied. Please allow location access in browser/phone settings.';
            break;
        case error.POSITION_UNAVAILABLE:
            lastHardwareFix = null;
            errorMsg = typeof t === 'function' ? t('gps_position_unavailable') : 'GPS signal unavailable. Turn ON Location/GPS and try retrying.';
            shouldAutoRetry = true;
            break;
        case error.TIMEOUT:
            errorMsg = typeof t === 'function' ? t('gps_timeout') : 'High-accuracy GPS timed out — waiting for a fresh phone GPS fix...';
            shouldAutoRetry = true;
            break;
        default:
            errorMsg = typeof t === 'function' ? t('gps_unknown_error') : 'An unknown GPS error occurred (' + error.message + ').';
            shouldAutoRetry = true;
            break;
    }

    if (shouldAutoRetry) {
        // Never publish a coarse network location as the bus position. Retry the high-accuracy watch.
        displayGpsError(`${errorMsg} Waiting for a fresh high-accuracy phone GPS fix.`, true);
        clearTimeout(retryTimer);
        retryTimer = setTimeout(() => {
            if (!hasReceivedFix) startGeolocationTracking();
        }, 8000);
    } else {
        displayGpsError(errorMsg);
    }
}

function displayGpsError(message, isWarningOnly = false) {
    const errorBox = document.getElementById('driverGpsError');
    const errorText = document.getElementById('driverGpsErrorText');
    const badge = document.getElementById('gpsConnectionStatus');
    const log = document.getElementById('gpsStatusMessage');

    if (errorBox) {
        errorBox.style.display = 'flex';
        errorBox.style.background = isWarningOnly ? '#fffbeb' : '';
        errorBox.style.borderColor = isWarningOnly ? '#f59e0b' : '';
        errorBox.style.color = isWarningOnly ? '#92400e' : '';
    }
    if (errorText) errorText.innerText = message;
    if (!isWarningOnly && badge) {
        badge.removeAttribute('data-i18n');
        badge.className = 'badge badge-danger';
        badge.innerText = typeof t === 'function' ? t('disp_status_denied') : 'GPS Inactive / Denied';
    }
    if (log) {
        log.removeAttribute('data-i18n');
        log.innerText = isWarningOnly ? `[GPS Warning]: ${message}` : `[GPS Error]: ${message}`;
    }
}

async function sendLocationToBackend(lat, lon, accuracy, speed, heading, clientTimestampMs = Date.now()) {
    if (!window.ACTIVE_TRIP) return;

    if (isSendingLocation) {
        latestQueuedForSend = { lat, lon, accuracy, speed, heading, clientTimestampMs };
        return;
    }

    const tripId = window.ACTIVE_TRIP.id || window.ACTIVE_TRIP.tripId;
    const busId = window.ACTIVE_TRIP.busId || window.ACTIVE_TRIP.bus_id;

    if (!tripId || !busId) {
        displayGpsError('Missing active trip or assigned bus ID.');
        return;
    }

    const payload = {
        trip_id: tripId,
        bus_id: busId,
        driver_id: window.ACTIVE_TRIP.driverId || window.ACTIVE_TRIP.driver_id || null,
        driver_name: window.ACTIVE_TRIP.driverName || window.ACTIVE_TRIP.driver_name || null,
        route_id: window.ACTIVE_TRIP.routeId || window.ACTIVE_TRIP.route_id || null,
        route_name: window.ACTIVE_TRIP.routeName || window.ACTIVE_TRIP.route_name || null,
        latitude: lat,
        longitude: lon,
        accuracy: accuracy,
        speed: speed,
        heading: heading,
        client_timestamp_ms: clientTimestampMs,
        timestamp: new Date(clientTimestampMs).toISOString()
    };

    isSendingLocation = true;
    let sendSucceeded = false;
    try {
        const response = await fetch('/driver/update-location', {
            method: 'POST',
            credentials: 'same-origin',
            headers: { 'Content-Type': 'application/json' },
            cache: 'no-store',
            body: JSON.stringify(payload)
        });

        const data = await response.json().catch(() => ({}));

        if (response.ok && data.success) {
            sendSucceeded = true;
            pointsSentCount++;
            const errBox = document.getElementById('driverGpsError');
            if (errBox && errBox.dataset.networkError === 'true') {
                errBox.style.display = 'none';
                errBox.dataset.networkError = 'false';
            }
            const suffix = typeof t === 'function' ? t('points_sent_suffix') : 'Points Sent';
            const cntEl = document.getElementById('dispPointsCount');
            if (cntEl) cntEl.innerText = `${pointsSentCount} ${suffix}`;
            const now = new Date().toLocaleTimeString();
            const lastUpdEl = document.getElementById('dispGpsLastUpdated');
            if (lastUpdEl) lastUpdEl.innerText = `Last Sent: ${now}`;
            const logEl = document.getElementById('gpsStatusMessage');
            if (logEl) {
                logEl.removeAttribute('data-i18n');
                const cached = window.LocationLabelResolver ? window.LocationLabelResolver.getCached(lat, lon) : null;
                const placeTag = (cached && cached.short_name) ? `${cached.short_name} — ` : '';
                const routeTag = (data.route_deviation_status && data.route_deviation_status !== 'ON_ROUTE')
                    ? ` [${data.route_deviation_status} v${data.route_version || 1}]`
                    : '';
                logEl.innerText = `[${now}] Actual GPS Sent: ${placeTag}${lat.toFixed(6)}, ${lon.toFixed(6)} (±${accuracy != null ? Math.round(accuracy) : '--'}m, ${speed} km/h)${routeTag}`;
            }
        } else if (response.status === 409 && data && data.trip_ended) {
            pendingGpsQueue = [];
            latestQueuedForSend = null;
            window.ACTIVE_TRIP = null;
            stopGeolocationTracking();
            releaseDriverWakeLock();
            const badge = document.getElementById('gpsConnectionStatus');
            if (badge) {
                badge.removeAttribute('data-i18n');
                badge.className = 'badge badge-secondary';
                badge.innerText = 'Trip Ended';
            }
            const logEl = document.getElementById('gpsStatusMessage');
            if (logEl) {
                logEl.removeAttribute('data-i18n');
                logEl.innerText = data.error || 'Trip has ended. GPS broadcasting stopped.';
            }
            displayGpsError(data.error || 'This trip has ended. GPS broadcasting stopped.', true);
            return;
        } else if (response.status === 401) {
            pendingGpsQueue = [];
            latestQueuedForSend = null;
            window.ACTIVE_TRIP = null;
            stopGeolocationTracking();
            releaseDriverWakeLock();
            const badge = document.getElementById('gpsConnectionStatus');
            if (badge) {
                badge.removeAttribute('data-i18n');
                badge.className = 'badge badge-warning';
                badge.innerText = 'Session Expired';
            }
            displayGpsError('Your driver session expired or the server restarted. Refresh and sign in again to resume GPS broadcasting or end the trip.', true);
            return;
        } else {
            if (response.status === 403) {
                pendingGpsQueue = [];
                latestQueuedForSend = null;
                window.ACTIVE_TRIP = null;
                stopGeolocationTracking();
                releaseDriverWakeLock();
            }
            displayGpsError(data.error || 'Server rejected telemetry update.');
            return;
        }
    } catch (err) {
        console.error('[Network broadcast error]:', err);
        if (pendingGpsQueue.length >= 5) pendingGpsQueue.shift();
        pendingGpsQueue.push(payload);
        const errBox = document.getElementById('driverGpsError');
        if (errBox) errBox.dataset.networkError = 'true';
        displayGpsError('Internet connection interrupted — buffering GPS fixes and retrying automatically when back online.', true);
    } finally {
        isSendingLocation = false;
        if (latestQueuedForSend && window.ACTIVE_TRIP) {
            const next = latestQueuedForSend;
            latestQueuedForSend = null;
            sendLocationToBackend(next.lat, next.lon, next.accuracy, next.speed, next.heading, next.clientTimestampMs);
        } else if (sendSucceeded && pendingGpsQueue.length > 0 && !isFlushingQueue && window.ACTIVE_TRIP) {
            flushPendingGpsQueue();
        }
    }

    if (sendSucceeded && window.FirebaseGpsSync && window.ACTIVE_TRIP) {
        window.FirebaseGpsSync.publishDriverLocation(busId, payload).then((fbRes) => {
            if (fbRes && fbRes.ok) {
                updateFirebaseSyncIndicator(`Firebase Synced (${new Date().toLocaleTimeString()})`, true);
            } else if (fbRes && !fbRes.unconfigured) {
                updateFirebaseSyncIndicator(`Firebase Sync Error: ${fbRes.error}`, false);
            }
        }).catch(() => {});
    }
}

async function flushPendingGpsQueue() {
    if (isFlushingQueue || isSendingLocation || pendingGpsQueue.length === 0 || !window.ACTIVE_TRIP) return;
    isFlushingQueue = true;
    isSendingLocation = true;
    try {
        while (pendingGpsQueue.length > 0 && window.ACTIVE_TRIP) {
            const nextFix = pendingGpsQueue[0];
            if (!nextFix || !nextFix.client_timestamp_ms || (Date.now() - nextFix.client_timestamp_ms) > MAX_FIX_AGE_MS) {
                // Drop expired (>30s) queued fix instead of letting it block newer fixes forever
                pendingGpsQueue.shift();
                continue;
            }
            const resp = await fetch('/driver/update-location', {
                method: 'POST',
                credentials: 'same-origin',
                headers: { 'Content-Type': 'application/json' },
                cache: 'no-store',
                body: JSON.stringify(nextFix)
            });
            if (resp.ok) {
                pendingGpsQueue.shift();
                pointsSentCount++;
                const suffix = typeof t === 'function' ? t('points_sent_suffix') : 'Points Sent';
                const cntEl = document.getElementById('dispPointsCount');
                if (cntEl) cntEl.innerText = `${pointsSentCount} ${suffix}`;
                const lastUpdEl = document.getElementById('dispGpsLastUpdated');
                if (lastUpdEl) lastUpdEl.innerText = `Last Sent: ${new Date().toLocaleTimeString()}`;
                continue;
            }
            if (resp.status === 401 || resp.status === 403 || resp.status === 409) {
                pendingGpsQueue = [];
                break;
            }
            if (resp.status >= 400 && resp.status < 500) {
                // Drop rejected point (e.g. stale timestamp or coarse accuracy) and continue flushing remaining points
                pendingGpsQueue.shift();
                continue;
            }
            // Server error (5xx): pause retry until next cycle
            break;
        }
    } catch (e) {
        // Network still offline: retry remaining non-expired fixes later
    } finally {
        isFlushingQueue = false;
        isSendingLocation = false;
        if (latestQueuedForSend && window.ACTIVE_TRIP) {
            const next = latestQueuedForSend;
            latestQueuedForSend = null;
            sendLocationToBackend(next.lat, next.lon, next.accuracy, next.speed, next.heading, next.clientTimestampMs);
        }
    }
}

function toggleSimulation() {
    if (window.ACTIVE_TRIP && window.IS_BROADCASTER_OWNER === false) {
        displayGpsError('Mirror Mode: Another device owns active GPS broadcasting for this trip.', true);
        return;
    }
    if (!('geolocation' in navigator)) {
        displayGpsError('Geolocation is not supported on this device.');
        return;
    }
    if (!window.ACTIVE_TRIP) {
        const log = document.getElementById('gpsStatusMessage');
        if (log) {
            log.removeAttribute('data-i18n');
            log.innerText = 'Click Start Trip first to acquire GPS and begin live broadcasting.';
        }
        return;
    }
    const log = document.getElementById('gpsStatusMessage');
    if (log) log.innerText = 'Requesting fresh high-accuracy GPS fix from device hardware...';
    startGeolocationTracking();
}

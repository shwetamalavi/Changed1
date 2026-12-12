/**
 * TRANSITX - Real-Time GPS Synchronization Layer
 * Connects Driver -> Firebase Realtime Database (when configured) + Spring Boot SSE Stream -> Admin & Student
 */
(function (global) {
    let configPromise = null;
    let firebaseReady = false;
    let firebaseDb = null;
    let firebaseInitError = null;
    let sseSource = null;
    let sseReconnectTimer = null;
    const sseListeners = new Set();

    async function init() {
        if (configPromise) return configPromise;
        configPromise = (async () => {
            try {
                const resp = await fetch('/api/firebase-config');
                const data = await resp.json();
                if (!data || !data.configured || !data.config || !data.config.databaseURL) {
                    firebaseReady = false;
                    firebaseInitError = 'Firebase Realtime Database credentials not configured in application.properties.';
                    return { ready: false, error: firebaseInitError };
                }
                if (typeof global.firebase === 'undefined' || typeof global.firebase.database !== 'function') {
                    firebaseReady = false;
                    firebaseInitError = 'Firebase Web SDK failed to load (offline or blocked).';
                    return { ready: false, error: firebaseInitError };
                }
                if (!global.firebase.apps || global.firebase.apps.length === 0) {
                    global.firebase.initializeApp(data.config);
                }
                firebaseDb = global.firebase.database();
                firebaseReady = true;
                firebaseInitError = null;
                return { ready: true, error: null };
            } catch (err) {
                firebaseReady = false;
                firebaseInitError = err && err.message ? err.message : 'Firebase initialization error.';
                return { ready: false, error: firebaseInitError };
            }
        })();
        return configPromise;
    }

    function ensureSseConnected(onStatus) {
        if (sseSource && sseSource.readyState !== 2) return;
        if (sseSource && sseSource.readyState === 2) {
            try { sseSource.close(); } catch (e) {}
            sseSource = null;
        }
        try {
            sseSource = new EventSource('/api/live-locations/stream');
            sseSource.onopen = () => {
                if (typeof onStatus === 'function') {
                    onStatus({ sseConnected: true, message: 'Live stream connected' });
                }
            };
            sseSource.addEventListener('bus-location', (evt) => {
                try {
                    const payload = JSON.parse(evt.data);
                    sseListeners.forEach(cb => {
                        try { cb(payload, 'sse'); } catch (e) {}
                    });
                } catch (e) {}
            });
            sseSource.onerror = () => {
                if (typeof onStatus === 'function') {
                    onStatus({ sseConnected: false, message: 'Live stream reconnecting...' });
                }
                if (sseSource && sseSource.readyState === 2) {
                    try { sseSource.close(); } catch (e) {}
                    sseSource = null;
                    clearTimeout(sseReconnectTimer);
                    sseReconnectTimer = setTimeout(() => ensureSseConnected(onStatus), 4000);
                }
            };
        } catch (err) {
            console.warn('[SSE Stream notice]:', err);
        }
    }

    async function publishDriverLocation(busId, payload) {
        const state = await init();
        if (!state.ready || !firebaseDb) {
            return { ok: false, unconfigured: true, error: state.error || 'Firebase not initialized' };
        }
        try {
            const record = {
                busId: Number(busId),
                tripId: payload.trip_id,
                driverId: payload.driver_id || null,
                driverName: payload.driver_name || null,
                routeId: payload.route_id || null,
                routeName: payload.route_name || null,
                latitude: Number(payload.latitude),
                longitude: Number(payload.longitude),
                accuracy: payload.accuracy != null ? Number(payload.accuracy) : null,
                speed: payload.speed != null ? Number(payload.speed) : 0,
                heading: payload.heading != null ? Number(payload.heading) : 0,
                timestamp: (payload.client_timestamp_ms != null && Number.isFinite(Number(payload.client_timestamp_ms)))
                    ? new Date(Number(payload.client_timestamp_ms)).toISOString()
                    : (payload.timestamp || new Date().toISOString()),
                updatedAtMs: (payload.client_timestamp_ms != null && Number.isFinite(Number(payload.client_timestamp_ms)))
                    ? Number(payload.client_timestamp_ms)
                    : Date.now()
            };
            await firebaseDb.ref(`busLocations/${busId}`).set(record);
            return { ok: true, mode: 'firebase' };
        } catch (err) {
            return { ok: false, error: err && err.message ? err.message : 'Firebase write failed' };
        }
    }

    async function subscribeBus(busId, onLocation, onStatus) {
        ensureSseConnected(onStatus);
        const sseHandler = (data, src) => {
            if (Number(data.bus_id || data.busId) === Number(busId)) {
                onLocation(data, src);
            }
        };
        sseListeners.add(sseHandler);

        const state = await init();
        let fbRef = null;
        let fbCb = null;
        if (state.ready && firebaseDb) {
            fbRef = firebaseDb.ref(`busLocations/${busId}`);
            fbCb = fbRef.on('value', (snapshot) => {
                const val = snapshot.val();
                if (val && val.latitude != null && val.longitude != null) {
                    onLocation(val, 'firebase');
                }
            }, (err) => {
                if (typeof onStatus === 'function') {
                    onStatus({ firebaseReady: false, error: err ? err.message : 'Firebase listener error' });
                }
            });
            if (typeof onStatus === 'function') {
                onStatus({ firebaseReady: true, mode: 'firebase+sse' });
            }
        } else if (typeof onStatus === 'function') {
            onStatus({ firebaseReady: false, error: state.error, mode: 'sse' });
        }

        return () => {
            sseListeners.delete(sseHandler);
            if (fbRef && fbCb) fbRef.off('value', fbCb);
        };
    }

    async function subscribeAllBuses(onLocation, onStatus) {
        ensureSseConnected(onStatus);
        const sseHandler = (data, src) => onLocation(data, src);
        sseListeners.add(sseHandler);

        const state = await init();
        let fbRef = null;
        let fbCb = null;
        if (state.ready && firebaseDb) {
            fbRef = firebaseDb.ref('busLocations');
            fbCb = fbRef.on('value', (snapshot) => {
                const all = snapshot.val() || {};
                Object.keys(all).forEach(k => {
                    const entry = all[k];
                    if (entry && entry.latitude != null && entry.longitude != null) {
                        onLocation(entry, 'firebase');
                    }
                });
            }, (err) => {
                if (typeof onStatus === 'function') {
                    onStatus({ firebaseReady: false, error: err ? err.message : 'Firebase listener error' });
                }
            });
            if (typeof onStatus === 'function') {
                onStatus({ firebaseReady: true, mode: 'firebase+sse' });
            }
        } else if (typeof onStatus === 'function') {
            onStatus({ firebaseReady: false, error: state.error, mode: 'sse' });
        }

        return () => {
            sseListeners.delete(sseHandler);
            if (fbRef && fbCb) fbRef.off('value', fbCb);
        };
    }

    async function clearBusLocation(busId) {
        const state = await init();
        if (!state.ready || !firebaseDb || !busId) {
            return { ok: false, unconfigured: true };
        }
        try {
            await firebaseDb.ref(`busLocations/${busId}`).remove();
            return { ok: true };
        } catch (err) {
            return { ok: false, error: err && err.message ? err.message : 'Firebase clear failed' };
        }
    }

    global.FirebaseGpsSync = {
        init,
        publishDriverLocation,
        clearBusLocation,
        subscribeBus,
        subscribeAllBuses
    };
})(window);

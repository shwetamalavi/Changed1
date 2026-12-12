/**
 * TRANSITX Shared Reverse-Geocoding Helper
 * Converts raw GPS latitude/longitude into full human-readable address details
 * via the cached backend endpoint (/api/geocode/reverse) across all dashboards.
 */
(function () {
    const cache = new Map();
    const inFlight = new Map();
    const MAX_CACHE = 300;

    function escapeHtml(str) {
        if (str == null) return '';
        return String(str).replace(/[&<>"']/g, (ch) => ({
            '&': '&amp;',
            '<': '&lt;',
            '>': '&gt;',
            '"': '&quot;',
            "'": '&#39;'
        }[ch]));
    }

    function makeKey(lat, lon) {
        const nLat = parseFloat(lat);
        const nLon = parseFloat(lon);
        if (!Number.isFinite(nLat) || !Number.isFinite(nLon)) return null;
        if (Math.abs(nLat) < 0.0001 && Math.abs(nLon) < 0.0001) return null;
        return `${nLat.toFixed(4)},${nLon.toFixed(4)}`;
    }

    function getCached(lat, lon) {
        const key = makeKey(lat, lon);
        return key ? (cache.get(key) || null) : null;
    }

    async function resolve(lat, lon) {
        const key = makeKey(lat, lon);
        if (!key) return null;
        if (cache.has(key)) return cache.get(key);
        if (inFlight.has(key)) return inFlight.get(key);

        const nLat = parseFloat(lat);
        const nLon = parseFloat(lon);
        const promise = (async () => {
            try {
                const resp = await fetch(`/api/geocode/reverse?lat=${encodeURIComponent(nLat)}&lon=${encodeURIComponent(nLon)}`);
                if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
                const data = await resp.json();
                if (data && data.success) {
                    if (cache.size >= MAX_CACHE) cache.clear();
                    cache.set(key, data);
                    return data;
                }
            } catch (err) {
                console.warn('[LocationLabelResolver]:', err);
            } finally {
                inFlight.delete(key);
            }
            return {
                success: true,
                latitude: nLat,
                longitude: nLon,
                short_name: `${nLat.toFixed(5)}, ${nLon.toFixed(5)}`,
                full_address: `GPS: ${nLat.toFixed(6)}, ${nLon.toFixed(6)}`,
                nearest_stop_label: null,
                source: 'coords-fallback'
            };
        })();

        inFlight.set(key, promise);
        return promise;
    }

    window.LocationLabelResolver = {
        makeKey,
        getCached,
        resolve,
        escapeHtml
    };
})();

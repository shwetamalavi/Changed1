(function () {
    'use strict';

    const state = {
        activeTab: 'live',
        activeCategory: 'all',
        map: null,
        routeLayers: {},
        busMarkers: {},
        busMarkerAnim: {},
        busDataById: {},
        selectedBusId: null,
        hasFittedBounds: false,
        pollTimer: null,
        pollInFlight: false,
        lastOverview: null
    };

    const TAB_TITLES = {
        live: 'Live fleet',
        buses: 'Buses',
        drivers: 'Drivers',
        students: 'Students',
        parents: 'Parents',
        routes: 'Routes and stops',
        assignments: 'Assignments',
        history: 'Trip history'
    };

    function escapeHtml(str) {
        if (str === null || str === undefined) return '';
        return String(str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    function syncUrlParam(key, value) {
        try {
            const url = new URL(window.location.href);
            if (value) url.searchParams.set(key, value);
            window.history.replaceState({}, '', url.toString());
        } catch (_) {}
    }

    function setText(id, val) {
        const el = document.getElementById(id);
        if (el) el.textContent = (val !== null && val !== undefined && val !== '') ? String(val) : '--';
    }

    function switchTab(tabId) {
        if (!TAB_TITLES[tabId]) tabId = 'live';
        state.activeTab = tabId;

        document.querySelectorAll('.sp-tab-pane').forEach(p => {
            p.classList.toggle('active', p.id === 'pane-' + tabId);
        });
        document.querySelectorAll('.sp-nav-item[data-tab]').forEach(btn => {
            btn.classList.toggle('active', btn.getAttribute('data-tab') === tabId);
        });

        setText('spPageTitle', TAB_TITLES[tabId]);
        closeMobileSidebar();
        syncUrlParam('tab', tabId);

        if (tabId === 'live' && state.map) {
            setTimeout(() => state.map.invalidateSize(), 120);
        }
    }

    function openMobileSidebar() {
        const sb = document.getElementById('spSidebar');
        const bd = document.getElementById('spSidebarBackdrop');
        if (sb) sb.classList.add('open');
        if (bd) bd.classList.add('open');
    }

    function closeMobileSidebar() {
        const sb = document.getElementById('spSidebar');
        const bd = document.getElementById('spSidebarBackdrop');
        if (sb) sb.classList.remove('open');
        if (bd) bd.classList.remove('open');
    }

    function matchesCategory(catValue) {
        if (state.activeCategory === 'all') return true;
        const val = (catValue || '').trim().toLowerCase();
        if (!val) return false;
        return val === state.activeCategory || val.split(',').map(s => s.trim()).includes(state.activeCategory);
    }

    function applyCategoryFilter(cat) {
        if (!['all', 'school', 'pu'].includes(cat)) cat = 'all';
        state.activeCategory = cat;
        state.hasFittedBounds = false;

        document.querySelectorAll('.sp-seg-btn[data-cat]').forEach(btn => {
            const active = btn.getAttribute('data-cat') === cat;
            btn.classList.toggle('active', active);
            btn.setAttribute('aria-pressed', active ? 'true' : 'false');
        });

        document.querySelectorAll('[data-category-item]').forEach(el => {
            const itemCat = el.getAttribute('data-category-item') || '';
            el.style.display = matchesCategory(itemCat) ? '' : 'none';
        });

        const countByPane = [
            ['#pane-buses tbody tr[data-category-item]', 'badge-buses'],
            ['#pane-drivers tbody tr[data-category-item]', 'badge-drivers'],
            ['#pane-students tbody tr[data-category-item]', 'badge-students'],
            ['#pane-parents tbody tr[data-category-item]', 'badge-parents'],
            ['#pane-routes .sp-route-card[data-category-item]', 'badge-routes'],
            ['#pane-assignments #assignmentsMainTable tbody tr[data-category-item]', 'badge-assignments']
        ];

        countByPane.forEach(([sel, badgeId]) => {
            const rows = Array.from(document.querySelectorAll(sel));
            const visCount = rows.filter(r => matchesCategory(r.getAttribute('data-category-item'))).length;
            const badge = document.getElementById(badgeId);
            if (badge) badge.textContent = String(visCount);
        });

        syncUrlParam('cat', cat);
        fetchLiveOverview();
    }

    function openModal(id) {
        const el = document.getElementById(id);
        if (el) el.classList.add('open');
    }

    function closeModal(id) {
        const el = document.getElementById(id);
        if (el) el.classList.remove('open');
    }

    function initBaseMap() {
        const container = document.getElementById('schoolPuLiveMap');
        if (!container || typeof L === 'undefined') return;

        const map = L.map(container, { zoomControl: true }).setView([13.9299, 75.5681], 12);
        L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
            maxZoom: 19,
            attribution: '&copy; OpenStreetMap contributors'
        }).addTo(map);
        state.map = map;
    }

    function buildBusMarkerIcon(bus) {
        let cls = 'on_route';
        if (bus.gpsLost) cls = 'gps_lost';
        else if (bus.delayed) cls = 'delayed';
        else if ((bus.category || '').toLowerCase() === 'pu') cls = 'pu_route';

        const html = `
            <div class="sp-bus-pin-row">
                <div class="sp-bus-circle ${cls}" title="${escapeHtml(bus.busNumber)}">
                    <span aria-hidden="true">&#128652;</span>
                </div>
                <span class="sp-bus-tag">${escapeHtml(bus.busNumber)}</span>
            </div>
        `;
        return L.divIcon({
            className: 'sp-bus-marker-wrap',
            html: html,
            iconSize: [120, 34],
            iconAnchor: [16, 16]
        });
    }

    function animateMarkerTo(busId, marker, targetLat, targetLon) {
        const current = marker.getLatLng();
        if (!current) {
            marker.setLatLng([targetLat, targetLon]);
            return;
        }
        const dLat = Math.abs(current.lat - targetLat);
        const dLon = Math.abs(current.lng - targetLon);
        if (dLat < 0.000005 && dLon < 0.000005) return;

        if (state.busMarkerAnim[busId]) {
            cancelAnimationFrame(state.busMarkerAnim[busId]);
            delete state.busMarkerAnim[busId];
        }

        const startLat = current.lat;
        const startLon = current.lng;
        const startTime = performance.now();
        const duration = 1800;

        function step(now) {
            const t = Math.min(1, (now - startTime) / duration);
            const eased = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
            const lat = startLat + (targetLat - startLat) * eased;
            const lon = startLon + (targetLon - startLon) * eased;
            marker.setLatLng([lat, lon]);
            if (t < 1) {
                state.busMarkerAnim[busId] = requestAnimationFrame(step);
            } else {
                delete state.busMarkerAnim[busId];
            }
        }
        state.busMarkerAnim[busId] = requestAnimationFrame(step);
    }

    function selectBus(busId) {
        state.selectedBusId = busId;
        renderInspector();
    }

    function renderInspector() {
        const bus = state.selectedBusId != null ? state.busDataById[state.selectedBusId] : null;
        const replaceBtn = document.getElementById('selReplaceBtn');

        if (!bus) {
            setText('selBusTitle', 'Selected: --');
            setText('selDriver', '--');
            setText('selRoute', '--');
            setText('selNextStop', '--');
            setText('selEta', '--');
            setText('selSpeed', '--');
            setText('selStudents', '--');
            setText('selUpdated', '--');
            if (replaceBtn) {
                replaceBtn.disabled = true;
                replaceBtn.removeAttribute('data-route-id');
            }
            return;
        }

        setText('selBusTitle', 'Selected: ' + bus.busNumber);
        setText('selDriver', bus.driverName || '--');
        setText('selRoute', bus.routeName || '--');
        setText('selNextStop', bus.nextStopName || '--');
        setText('selEta', bus.etaText || '--');
        setText('selSpeed', (bus.speedKmh !== null && bus.speedKmh !== undefined) ? (bus.speedKmh + ' km/h') : '--');

        const stuText = (bus.capacity != null)
            ? ((bus.studentsAssigned != null ? bus.studentsAssigned : 0) + ' / ' + bus.capacity)
            : '--';
        setText('selStudents', stuText);
        setText('selUpdated', bus.updatedLabel || '--');

        if (replaceBtn) {
            replaceBtn.disabled = !bus.routeId;
            if (bus.routeId) {
                replaceBtn.setAttribute('data-route-id', String(bus.routeId));
                replaceBtn.setAttribute('data-bus-id', String(bus.busId));
            }
        }
    }

    function renderRoutesAndMarkers(overview) {
        if (!state.map) return;

        const boundsPts = [];
        const visibleRouteIds = new Set();

        (overview.routes || []).forEach(r => {
            visibleRouteIds.add(r.id);
            const pts = (r.stops || []).map(st => [st.latitude, st.longitude]);
            pts.forEach(p => boundsPts.push(p));

            if (!state.routeLayers[r.id]) {
                const group = L.layerGroup().addTo(state.map);
                const color = ((r.category || '').toLowerCase() === 'pu') ? '#0f9d58' : '#1d4ed8';
                if (pts.length >= 2) {
                    L.polyline(pts, { color, weight: 4, opacity: 0.78, lineJoin: 'round', lineCap: 'round' }).addTo(group);
                }
                (r.stops || []).forEach(st => {
                    L.circleMarker([st.latitude, st.longitude], {
                        radius: 4.5,
                        color: '#ffffff',
                        weight: 1.5,
                        fillColor: color,
                        fillOpacity: 0.95
                    }).bindTooltip(escapeHtml(st.stopName), { direction: 'top' }).addTo(group);
                });
                state.routeLayers[r.id] = group;
            }
        });

        // Remove filtered-out routes
        Object.keys(state.routeLayers).forEach(rIdStr => {
            const rId = Number(rIdStr);
            if (!visibleRouteIds.has(rId)) {
                state.map.removeLayer(state.routeLayers[rIdStr]);
                delete state.routeLayers[rIdStr];
            }
        });

        // Update bus map markers cleanly without recreation
        const activeGpsBusIds = new Set();
        const newBusMap = {};
        (overview.buses || []).forEach(bus => {
            newBusMap[bus.busId] = bus;
            if (bus.onTrip && bus.lat !== null && bus.lon !== null) {
                activeGpsBusIds.add(bus.busId);
                boundsPts.push([bus.lat, bus.lon]);
                const existing = state.busMarkers[bus.busId];
                if (!existing) {
                    const marker = L.marker([bus.lat, bus.lon], {
                        icon: buildBusMarkerIcon(bus),
                        zIndexOffset: 500
                    }).addTo(state.map);
                    marker.on('click', () => selectBus(bus.busId));
                    state.busMarkers[bus.busId] = marker;
                } else {
                    animateMarkerTo(bus.busId, existing, bus.lat, bus.lon);
                    existing.setIcon(buildBusMarkerIcon(bus));
                }
            }
        });
        state.busDataById = newBusMap;

        Object.keys(state.busMarkers).forEach(bIdStr => {
            const bId = Number(bIdStr);
            if (!activeGpsBusIds.has(bId)) {
                if (state.busMarkerAnim[bId]) {
                    cancelAnimationFrame(state.busMarkerAnim[bId]);
                    delete state.busMarkerAnim[bId];
                }
                state.map.removeLayer(state.busMarkers[bIdStr]);
                delete state.busMarkers[bIdStr];
            }
        });

        if (!state.hasFittedBounds && boundsPts.length > 0) {
            try {
                state.map.fitBounds(boundsPts, { padding: [36, 36], maxZoom: 14 });
                state.hasFittedBounds = true;
            } catch (_) {}
        }

        // Preserve selection if still visible; otherwise auto-pick first live or assigned bus
        if (state.selectedBusId == null || !newBusMap[state.selectedBusId]) {
            const firstLive = (overview.buses || []).find(b => b.onTrip);
            const firstAny = firstLive || (overview.buses || [])[0];
            state.selectedBusId = firstAny ? firstAny.busId : null;
        }
        renderInspector();
    }

    function renderKpis(kpis) {
        if (!kpis) return;
        setText('kpiBusesOnTrip', `${kpis.activeTrips} / ${kpis.totalBuses}`);
        setText('kpiBusesSub', `${kpis.idleBuses} idle`);
        setText('kpiStudentsAssigned', String(kpis.studentsAssigned));
        setText('kpiStudentsSub', `${kpis.studentsWithoutBus} without a bus`);
        setText('kpiParentsLinked', String(kpis.parentsLinked));
        setText('kpiParentsSub', `${kpis.childrenUnlinked} children unlinked`);
        setText('kpiNeedsAttention', String(kpis.needsAttention));
        setText('kpiAttentionSub', `${kpis.delayedCount} delay, ${kpis.gpsLostCount} GPS lost`);
    }

    function renderAlerts(alerts) {
        const container = document.getElementById('liveAlertsList');
        if (!container) return;
        if (!alerts || alerts.length === 0) {
            container.innerHTML = '<div class="sp-alert-empty">No active delays or GPS alerts.</div>';
            return;
        }
        container.innerHTML = alerts.map(a => `
            <div class="sp-alert-item ${a.severity === 'danger' ? 'danger' : 'warning'}"
                 data-bus-id="${a.busId != null ? a.busId : ''}" style="cursor:pointer;">
                ${escapeHtml(a.message)}
            </div>
        `).join('');
        container.querySelectorAll('.sp-alert-item[data-bus-id]').forEach(item => {
            item.addEventListener('click', () => {
                const bid = parseInt(item.getAttribute('data-bus-id'), 10);
                if (!isNaN(bid)) {
                    selectBus(bid);
                    const marker = state.busMarkers[bid];
                    if (marker && state.map) state.map.panTo(marker.getLatLng());
                }
            });
        });
    }

    function renderTodaysTrips(rows) {
        const tbody = document.getElementById('todaysTripsBody');
        if (!tbody) return;
        if (!rows || rows.length === 0) {
            tbody.innerHTML = '<tr><td colspan="4" class="sp-empty-state">No School or PU trips found for this filter.</td></tr>';
            return;
        }
        tbody.innerHTML = rows.map(r => {
            const busLabel = escapeHtml(r.busNumber || '--');
            const routeLabel = escapeHtml(r.routeName || '--');
            const drvLabel = escapeHtml(r.driverName || '--');
            const pillCls = ['green', 'amber', 'red', 'blue', 'grey'].includes(r.statusTone) ? r.statusTone : 'grey';
            return `
                <tr data-bus-id="${r.busId != null ? r.busId : ''}" style="cursor:${r.busId != null ? 'pointer' : 'default'};">
                    <td><strong>${busLabel}</strong></td>
                    <td>${routeLabel}</td>
                    <td>${drvLabel}</td>
                    <td><span class="sp-pill ${pillCls}">${escapeHtml(r.statusLabel || '--')}</span></td>
                </tr>
            `;
        }).join('');

        tbody.querySelectorAll('tr[data-bus-id]').forEach(tr => {
            tr.addEventListener('click', () => {
                const bid = parseInt(tr.getAttribute('data-bus-id'), 10);
                if (!isNaN(bid)) {
                    selectBus(bid);
                    const marker = state.busMarkers[bid];
                    if (marker && state.map) state.map.panTo(marker.getLatLng());
                }
            });
        });
    }

    async function fetchLiveOverview() {
        if (state.pollInFlight) return;
        state.pollInFlight = true;
        try {
            const resp = await fetch(`/school-pu/admin/api/live-overview?cat=${encodeURIComponent(state.activeCategory)}`, {
                headers: { 'Accept': 'application/json' },
                cache: 'no-store'
            });
            if (!resp.ok) {
                setText('liveTelemetryStatus', 'Live sync paused (' + resp.status + ')');
                return;
            }
            const data = await resp.json();
            if (!data || !data.success) return;

            state.lastOverview = data;
            renderKpis(data.kpis);
            renderRoutesAndMarkers(data);
            renderAlerts(data.alerts);
            renderTodaysTrips(data.todaysTrips);

            const activeCount = data.kpis ? data.kpis.activeTrips : 0;
            setText('liveTelemetryStatus', activeCount > 0 ? `${activeCount} live · 2.5s refresh` : 'Live monitor · 2.5s refresh');
        } catch (_) {
            setText('liveTelemetryStatus', 'Reconnecting...');
        } finally {
            state.pollInFlight = false;
        }
    }

    function startPolling() {
        if (state.pollTimer) clearInterval(state.pollTimer);
        state.pollTimer = setInterval(() => {
            if (document.visibilityState === 'visible') {
                fetchLiveOverview();
            }
        }, 2500);
    }

    function filterStopOptionsForRoute(routeSelect, preserveSelection) {
        const targetsAttr = routeSelect.getAttribute('data-stop-targets') || '';
        const routeId = routeSelect.value || '';
        targetsAttr.split(',').map(s => s.trim()).filter(Boolean).forEach(targetId => {
            const sel = document.getElementById(targetId);
            if (!sel) return;
            const currentVal = sel.value;
            let currentStillValid = false;
            Array.from(sel.options).forEach(opt => {
                const optRoute = opt.getAttribute('data-route-id');
                if (!optRoute) {
                    opt.hidden = false;
                    opt.disabled = false;
                    return;
                }
                const match = !routeId || optRoute === routeId;
                opt.hidden = !match;
                opt.disabled = !match;
                if (match && opt.value === currentVal) currentStillValid = true;
            });
            if (!preserveSelection || !currentStillValid) {
                if (routeId && !currentStillValid) sel.value = '';
            }
        });
    }

    function openEditBusModal(btn) {
        const id = btn.getAttribute('data-id');
        document.getElementById('editBusForm').action = '/school-pu/admin/bus/edit/' + id;
        document.getElementById('ebNumber').value = btn.getAttribute('data-number') || '';
        document.getElementById('ebName').value = btn.getAttribute('data-name') || '';
        document.getElementById('ebCap').value = btn.getAttribute('data-cap') || '40';
        const st = (btn.getAttribute('data-status') || 'active').toLowerCase();
        document.getElementById('ebStatus').value = (st === 'available') ? 'active'
            : (st === 'maintenance' ? 'in_repair' : (st === 'inactive' ? 'out_of_service' : st));
        document.getElementById('ebCat').value = (btn.getAttribute('data-cat') || 'school').toLowerCase();
        openModal('editBusModal');
    }

    function openEditDriverModal(btn) {
        const id = btn.getAttribute('data-id');
        document.getElementById('editDriverForm').action = '/school-pu/admin/driver/edit/' + id;
        document.getElementById('edName').value = btn.getAttribute('data-name') || '';
        document.getElementById('edEmail').value = btn.getAttribute('data-email') || '';
        document.getElementById('edPhone').value = btn.getAttribute('data-phone') || '';
        document.getElementById('edLicense').value = btn.getAttribute('data-license') || '';
        document.getElementById('edExp').value = btn.getAttribute('data-exp') || '0';
        document.getElementById('edStatus').value = (btn.getAttribute('data-status') || 'available').toLowerCase();
        document.getElementById('edCat').value = (btn.getAttribute('data-cat') || 'school').toLowerCase();
        openModal('editDriverModal');
    }

    function openEditStudentModal(btn) {
        const id = btn.getAttribute('data-id');
        document.getElementById('editStudentForm').action = '/school-pu/admin/student/edit/' + id;
        document.getElementById('esName').value = btn.getAttribute('data-name') || '';
        document.getElementById('esEmail').value = btn.getAttribute('data-email') || '';
        document.getElementById('esRoll').value = btn.getAttribute('data-roll') || '';
        document.getElementById('esPhone').value = btn.getAttribute('data-phone') || '';
        document.getElementById('esCat').value = (btn.getAttribute('data-cat') || 'school').toLowerCase();
        document.getElementById('esGrade').value = btn.getAttribute('data-grade') || '';
        document.getElementById('esSec').value = btn.getAttribute('data-sec') || '';
        const routeSel = document.getElementById('esRouteId');
        routeSel.value = btn.getAttribute('data-route-id') || '';
        document.getElementById('esBusId').value = btn.getAttribute('data-bus-id') || '';
        filterStopOptionsForRoute(routeSel, false);
        document.getElementById('esPickupId').value = btn.getAttribute('data-pstop-id') || '';
        document.getElementById('esDropId').value = btn.getAttribute('data-dstop-id') || '';
        document.getElementById('esPTime').value = btn.getAttribute('data-ptime') || '';
        document.getElementById('esDTime').value = btn.getAttribute('data-dtime') || '';
        openModal('editStudentModal');
    }

    function openEditParentModal(btn) {
        const id = btn.getAttribute('data-id');
        document.getElementById('editParentForm').action = '/school-pu/admin/parent/edit/' + id;
        document.getElementById('epName').value = btn.getAttribute('data-name') || '';
        document.getElementById('epEmail').value = btn.getAttribute('data-email') || '';
        document.getElementById('epPhone').value = btn.getAttribute('data-phone') || '';
        document.getElementById('epAddress').value = btn.getAttribute('data-address') || '';
        openModal('editParentModal');
    }

    function openEditChildLinkModal(btn) {
        const mapId = btn.getAttribute('data-map-id');
        document.getElementById('editChildLinkForm').action = '/school-pu/admin/parent/link-edit/' + mapId;
        setText('eclTitle', 'Edit Schedule: ' + (btn.getAttribute('data-student') || 'Student'));
        document.getElementById('eclRel').value = btn.getAttribute('data-rel') || 'Parent';
        const routeSel = document.getElementById('eclRouteId');
        routeSel.value = btn.getAttribute('data-route-id') || '';
        filterStopOptionsForRoute(routeSel, false);
        document.getElementById('eclPickupId').value = btn.getAttribute('data-pstop-id') || '';
        document.getElementById('eclDropId').value = btn.getAttribute('data-dstop-id') || '';
        document.getElementById('eclPTime').value = btn.getAttribute('data-ptime') || '';
        document.getElementById('eclDTime').value = btn.getAttribute('data-dtime') || '';
        openModal('editChildLinkModal');
    }

    function openAddStopForRoute(btn) {
        const rid = btn.getAttribute('data-id');
        const sel = document.getElementById('asRouteId');
        if (sel && rid) sel.value = rid;
        openModal('addStopModal');
    }

    function openEditRouteModal(btn) {
        const id = btn.getAttribute('data-id');
        document.getElementById('editRouteForm').action = '/school-pu/admin/route/edit/' + id;
        document.getElementById('erName').value = btn.getAttribute('data-name') || '';
        document.getElementById('erSource').value = btn.getAttribute('data-source') || '';
        document.getElementById('erDest').value = btn.getAttribute('data-dest') || '';
        document.getElementById('erSLat').value = btn.getAttribute('data-slat') || '';
        document.getElementById('erSLon').value = btn.getAttribute('data-slon') || '';
        document.getElementById('erDLat').value = btn.getAttribute('data-dlat') || '';
        document.getElementById('erDLon').value = btn.getAttribute('data-dlon') || '';
        document.getElementById('erDep').value = btn.getAttribute('data-dep') || '07:45 AM';
        document.getElementById('erArr').value = btn.getAttribute('data-arr') || '08:45 AM';
        document.getElementById('erDist').value = btn.getAttribute('data-dist') || '10';
        document.getElementById('erCat').value = (btn.getAttribute('data-cat') || 'school').toLowerCase();
        document.getElementById('erDesc').value = btn.getAttribute('data-desc') || '';
        openModal('editRouteModal');
    }

    function openEditStopModal(btn) {
        const id = btn.getAttribute('data-id');
        document.getElementById('editStopForm').action = '/school-pu/admin/stop/edit/' + id;
        document.getElementById('estName').value = btn.getAttribute('data-name') || '';
        document.getElementById('estLat').value = btn.getAttribute('data-lat') || '';
        document.getElementById('estLon').value = btn.getAttribute('data-lon') || '';
        document.getElementById('estOrder').value = btn.getAttribute('data-order') || '1';
        document.getElementById('estSched').value = btn.getAttribute('data-sched') || '';
        openModal('editStopModal');
    }

    function setupPlaceAutocomplete(inputEl) {
        const wrap = inputEl.closest('.sp-ac-wrap');
        const menu = wrap ? wrap.querySelector('.sp-ac-menu') : null;
        if (!menu) return;

        const latInput = document.getElementById(inputEl.getAttribute('data-lat-target'));
        const lonInput = document.getElementById(inputEl.getAttribute('data-lon-target'));

        let timer = null;
        let reqSeq = 0;
        let items = [];
        let activeIdx = -1;

        function closeMenu() {
            menu.classList.remove('open');
            menu.innerHTML = '';
            items = [];
            activeIdx = -1;
        }

        function highlightActive() {
            const rows = menu.querySelectorAll('.sp-ac-item');
            rows.forEach((r, idx) => r.classList.toggle('active', idx === activeIdx));
            if (activeIdx >= 0 && rows[activeIdx]) {
                rows[activeIdx].scrollIntoView({ block: 'nearest' });
            }
        }

        async function selectItem(item) {
            inputEl.value = item.name || item.description || '';
            let lat = item.latitude != null ? item.latitude : item.lat;
            let lon = item.longitude != null ? item.longitude : item.lon;

            if ((lat == null || lon == null) && item.place_id) {
                try {
                    const res = await fetch('/api/admin/places/details?place_id=' + encodeURIComponent(item.place_id));
                    if (res.ok) {
                        const d = await res.json();
                        const pt = d.result || d;
                        lat = pt.latitude != null ? pt.latitude : pt.lat;
                        lon = pt.longitude != null ? pt.longitude : pt.lon;
                    }
                } catch (_) {}
            }

            if (latInput && lat != null) latInput.value = Number(lat).toFixed(6);
            if (lonInput && lon != null) lonInput.value = Number(lon).toFixed(6);
            closeMenu();
        }

        function renderGroups(savedStops, generalPlaces) {
            const all = [];
            let html = '';

            if (savedStops.length > 0) {
                html += '<div class="sp-ac-group">Saved bus stops</div>';
                savedStops.forEach(s => {
                    const idx = all.length;
                    all.push(s);
                    html += `<div class="sp-ac-item" data-idx="${idx}">
                        <div class="sp-ac-name">${escapeHtml(s.name)}</div>
                        <div class="sp-ac-sub">${escapeHtml(s.subtitle || 'Saved bus stop')}</div>
                    </div>`;
                });
            }

            if (generalPlaces.length > 0) {
                html += '<div class="sp-ac-group">Places</div>';
                generalPlaces.forEach(p => {
                    const idx = all.length;
                    all.push(p);
                    html += `<div class="sp-ac-item" data-idx="${idx}">
                        <div class="sp-ac-name">${escapeHtml(p.name || p.description)}</div>
                        <div class="sp-ac-sub">${escapeHtml(p.subtitle || p.formatted_address || p.description || '')}</div>
                    </div>`;
                });
            }

            if (all.length === 0) {
                html = '<div class="sp-ac-item"><div class="sp-ac-sub">No places found</div></div>';
            }

            items = all;
            activeIdx = -1;
            menu.innerHTML = html;
            menu.classList.add('open');

            menu.querySelectorAll('.sp-ac-item[data-idx]').forEach(el => {
                el.addEventListener('mousedown', (e) => {
                    e.preventDefault();
                    const idx = parseInt(el.getAttribute('data-idx'), 10);
                    if (items[idx]) selectItem(items[idx]);
                });
            });
        }

        async function runSearch(q) {
            const mySeq = ++reqSeq;
            menu.innerHTML = '<div class="sp-ac-item"><div class="sp-ac-sub">Searching...</div></div>';
            menu.classList.add('open');
            try {
                const res = await fetch('/api/admin/places/autocomplete?q=' + encodeURIComponent(q), {
                    headers: { 'Accept': 'application/json' }
                });
                if (mySeq !== reqSeq) return;
                if (!res.ok) {
                    menu.innerHTML = '<div class="sp-ac-item"><div class="sp-ac-sub">Search unavailable</div></div>';
                    return;
                }
                const data = await res.json();
                if (mySeq !== reqSeq) return;
                renderGroups(data.bus_stops || [], data.general_places || data.predictions || []);
            } catch (_) {
                if (mySeq === reqSeq) {
                    menu.innerHTML = '<div class="sp-ac-item"><div class="sp-ac-sub">Network error searching places</div></div>';
                }
            }
        }

        inputEl.addEventListener('input', () => {
            if (latInput) latInput.value = '';
            if (lonInput) lonInput.value = '';
            const q = inputEl.value.trim();
            if (timer) clearTimeout(timer);
            if (q.length < 2) {
                closeMenu();
                return;
            }
            timer = setTimeout(() => runSearch(q), 300);
        });

        inputEl.addEventListener('keydown', (e) => {
            if (!menu.classList.contains('open') || items.length === 0) {
                if (e.key === 'Escape') closeMenu();
                return;
            }
            if (e.key === 'ArrowDown') {
                e.preventDefault();
                activeIdx = (activeIdx + 1) % items.length;
                highlightActive();
            } else if (e.key === 'ArrowUp') {
                e.preventDefault();
                activeIdx = activeIdx <= 0 ? items.length - 1 : activeIdx - 1;
                highlightActive();
            } else if (e.key === 'Enter' && activeIdx >= 0 && items[activeIdx]) {
                e.preventDefault();
                selectItem(items[activeIdx]);
            } else if (e.key === 'Escape') {
                closeMenu();
            }
        });

        inputEl.addEventListener('blur', () => {
            setTimeout(closeMenu, 180);
        });
    }

    function updateAssignmentCapacityWarning() {
        const busSel = document.getElementById('amBusSelect');
        const warnEl = document.getElementById('amCapacityWarn');
        const stuCount = parseInt(document.getElementById('amStuCount').value || '0', 10);
        if (!busSel || !warnEl) return;

        const opt = busSel.options[busSel.selectedIndex];
        const cap = opt ? parseInt(opt.getAttribute('data-cap') || '0', 10) : 0;
        if (busSel.value && cap > 0 && stuCount > cap) {
            warnEl.textContent = `Capacity warning: Selected bus has ${cap} seats, which is fewer than the ${stuCount} students assigned to this route.`;
            warnEl.style.display = 'block';
        } else {
            warnEl.style.display = 'none';
        }
    }

    function toggleAssignmentTempDates() {
        const mode = document.getElementById('amMode').value;
        const isTemp = mode === 'temporary';
        document.querySelectorAll('.am-temp-only').forEach(el => {
            el.style.display = isTemp ? '' : 'none';
        });
        const fromEl = document.getElementById('amEffFrom');
        const toEl = document.getElementById('amEffTo');
        if (fromEl) fromEl.required = isTemp;
        if (toEl) toEl.required = isTemp;
        if (isTemp && fromEl && !fromEl.value) {
            const today = new Date().toISOString().slice(0, 10);
            fromEl.value = today;
            if (toEl && !toEl.value) toEl.value = today;
        }
    }

    function openRouteAssignmentModal(routeId, actionType) {
        const row = document.querySelector(`#assignmentsMainTable tbody tr[data-route-id="${routeId}"]`);
        if (!row) {
            switchTab('assignments');
            return;
        }

        const routeName = row.getAttribute('data-route-name') || 'Route';
        const stuCount = parseInt(row.getAttribute('data-stu-count') || '0', 10);
        const curBusId = row.getAttribute('data-bus-id') || '';
        const curBusNum = row.getAttribute('data-bus-num') || 'None';
        const curDriverId = row.getAttribute('data-driver-id') || '';
        const curDriverName = row.getAttribute('data-driver-name') || 'None';

        const titles = {
            ASSIGN: 'Assign Bus & Driver',
            REPLACE_BUS: 'Replace Bus on Route',
            REPLACE_DRIVER: 'Replace Driver on Route'
        };
        setText('amTitle', titles[actionType] || 'Assign / Replace');
        document.getElementById('amRouteId').value = String(routeId);
        document.getElementById('amActionType').value = actionType || 'ASSIGN';
        document.getElementById('amStuCount').value = String(stuCount);
        setText('amRouteSummary', `${routeName} · ${stuCount} assigned students`);
        setText('amCurrentSummary', `Current bus: ${curBusNum} · Current driver: ${curDriverName}`);

        const busSel = document.getElementById('amBusSelect');
        const drvSel = document.getElementById('amDriverSelect');

        Array.from(busSel.options).forEach(opt => {
            if (!opt.value) {
                opt.hidden = (actionType === 'REPLACE_BUS');
                opt.disabled = (actionType === 'REPLACE_BUS');
                return;
            }
            const st = (opt.getAttribute('data-status') || '').toLowerCase();
            const isAvail = st === 'active' || st === 'available';
            const onTrip = opt.getAttribute('data-active-trip') === 'true';
            const assignedR = opt.getAttribute('data-assigned-route') || '';
            const sameBus = opt.value === curBusId;

            let allow = isAvail && !onTrip && (!assignedR || assignedR === String(routeId));
            if (actionType === 'REPLACE_BUS' && sameBus) allow = false;
            if (actionType === 'REPLACE_DRIVER' && sameBus) allow = true;

            opt.hidden = !allow;
            opt.disabled = !allow;
        });

        Array.from(drvSel.options).forEach(opt => {
            if (!opt.value) {
                opt.hidden = (actionType === 'REPLACE_DRIVER');
                opt.disabled = (actionType === 'REPLACE_DRIVER');
                return;
            }
            const st = (opt.getAttribute('data-status') || '').toLowerCase();
            const isAvail = st === 'available';
            const assignedR = opt.getAttribute('data-assigned-route') || '';
            const sameDrv = opt.value === curDriverId;

            let allow = isAvail && (!assignedR || assignedR === String(routeId));
            if (actionType === 'REPLACE_DRIVER' && sameDrv) allow = false;
            if (actionType === 'REPLACE_BUS' && sameDrv) allow = true;

            opt.hidden = !allow;
            opt.disabled = !allow;
        });

        busSel.value = (actionType === 'REPLACE_BUS') ? '' : curBusId;
        drvSel.value = (actionType === 'REPLACE_DRIVER') ? '' : curDriverId;

        // Detect live trip on this route from latest telemetry
        const liveBus = state.lastOverview && (state.lastOverview.buses || []).find(b => Number(b.routeId) === Number(routeId) && b.onTrip);
        const brkChk = document.getElementById('amBreakdownChk');
        const oldBusSel = document.getElementById('amOldBusStatus');
        const oldDrvSel = document.getElementById('amOldDriverStatus');
        if (brkChk) {
            brkChk.checked = Boolean(liveBus && (actionType === 'REPLACE_BUS' || actionType === 'REPLACE_DRIVER'));
        }
        if (oldBusSel) oldBusSel.value = (liveBus && actionType === 'REPLACE_BUS') ? 'in_repair' : '';
        if (oldDrvSel) oldDrvSel.value = (actionType === 'REPLACE_DRIVER') ? 'on_leave' : '';

        document.getElementById('amMode').value = 'permanent';
        document.getElementById('amReason').value = (actionType === 'REPLACE_BUS' && liveBus) ? 'Mid-trip bus breakdown' : '';
        toggleAssignmentTempDates();
        updateAssignmentCapacityWarning();
        openModal('assignmentModal');
    }

    function init() {
        const root = document.getElementById('spAdminApp');
        const initialTab = root ? (root.getAttribute('data-initial-tab') || 'live') : 'live';
        const initialCat = root ? (root.getAttribute('data-initial-cat') || 'all') : 'all';

        const urlParams = new URLSearchParams(window.location.search);
        const tab = urlParams.get('tab') || initialTab;
        const cat = urlParams.get('cat') || initialCat;

        document.querySelectorAll('.sp-nav-item[data-tab]').forEach(btn => {
            btn.addEventListener('click', () => switchTab(btn.getAttribute('data-tab')));
        });
        document.querySelectorAll('.sp-seg-btn[data-cat]').forEach(btn => {
            btn.addEventListener('click', () => applyCategoryFilter(btn.getAttribute('data-cat')));
        });

        document.querySelectorAll('.sp-route-stop-source').forEach(sel => {
            sel.addEventListener('change', () => filterStopOptionsForRoute(sel, true));
        });
        document.querySelectorAll('.sp-place-input').forEach(setupPlaceAutocomplete);

        const amBus = document.getElementById('amBusSelect');
        const amMode = document.getElementById('amMode');
        if (amBus) amBus.addEventListener('change', updateAssignmentCapacityWarning);
        if (amMode) amMode.addEventListener('change', toggleAssignmentTempDates);

        const menuBtn = document.getElementById('spMobileMenuBtn');
        const closeBtn = document.getElementById('spMobileCloseBtn');
        const backdrop = document.getElementById('spSidebarBackdrop');
        if (menuBtn) menuBtn.addEventListener('click', openMobileSidebar);
        if (closeBtn) closeBtn.addEventListener('click', closeMobileSidebar);
        if (backdrop) backdrop.addEventListener('click', closeMobileSidebar);

        const topCreateBtn = document.getElementById('spTopCreateRouteBtn');
        if (topCreateBtn) topCreateBtn.addEventListener('click', () => openModal('addRouteModal'));

        const selReplaceBtn = document.getElementById('selReplaceBtn');
        if (selReplaceBtn) {
            selReplaceBtn.addEventListener('click', () => {
                const routeId = selReplaceBtn.getAttribute('data-route-id');
                if (routeId) {
                    openRouteAssignmentModal(parseInt(routeId, 10), 'REPLACE_BUS');
                } else {
                    switchTab('assignments');
                }
            });
        }

        document.querySelectorAll('[data-close-modal]').forEach(btn => {
            btn.addEventListener('click', () => closeModal(btn.getAttribute('data-close-modal')));
        });
        document.querySelectorAll('.sp-modal').forEach(modal => {
            modal.addEventListener('click', (e) => {
                if (e.target === modal) modal.classList.remove('open');
            });
        });

        initBaseMap();
        applyCategoryFilter(cat);
        switchTab(tab);
        startPolling();
    }

    window.SPAdmin = {
        state,
        switchTab,
        applyCategoryFilter,
        matchesCategory,
        openModal,
        closeModal,
        setText,
        selectBus,
        fetchLiveOverview,
        openEditBusModal,
        openEditDriverModal,
        openEditStudentModal,
        openEditParentModal,
        openEditChildLinkModal,
        openAddStopForRoute,
        openEditRouteModal,
        openEditStopModal,
        openRouteAssignmentModal
    };

    document.addEventListener('DOMContentLoaded', init);
})();

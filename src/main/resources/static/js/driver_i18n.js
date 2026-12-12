/**
 * TRANSITX - Driver Module Centralized Bilingual System (ಕನ್ನಡ / English)
 * 
 * Features:
 * 1. Instant language switching without page reload.
 * 2. Persistent storage via localStorage ('driver_language').
 * 3. First-time language selection modal prompt.
 * 4. Translation helper t(key) for JavaScript alerts, confirmations & GPS telemetry.
 * 5. Dynamic DOM updater for all [data-i18n] elements.
 * 6. Preserves technical data (bus numbers, coordinates, speeds, timestamps).
 */

const DRIVER_TRANSLATIONS = {
    en: {
        // Header & Profile
        app_title: "TRANSITX - Real-Time Bus Tracking",
        driver_console_title: "Driver Console",
        driver_console_prefix: "Driver Console: ",
        license: "License: ",
        phone: "Phone: ",
        experience: "Experience: ",
        years: "Years",
        trip_in_progress: "Trip In Progress",
        off_duty: "Off Duty / Ready",
        language_switch_btn: "Language: English",
        lang_kannada: "ಕನ್ನಡ (Kannada)",
        lang_english: "English",

        // Language Modal
        select_lang_title: "Select Your Language / ನಿಮ್ಮ ಭಾಷೆಯನ್ನು ಆಯ್ಕೆಮಾಡಿ",
        select_lang_subtitle: "Choose your preferred language for the Driver Console. You can change this anytime from the header button.",
        select_lang_kannada_btn: "ಕನ್ನಡ (Kannada)",
        select_lang_english_btn: "English",

        // Start Journey Form
        start_new_journey: "Start New Journey",
        start_journey_desc: "Select the bus and route assigned to you for today's trip. Buses are assigned dynamically.",
        select_bus_fleet: "Select Bus Fleet *",
        choose_bus_placeholder: "-- Choose Bus --",
        select_route: "Select Route *",
        choose_route_placeholder: "-- Choose Route --",
        journey_remarks: "Journey Remarks / Shift (Optional)",
        journey_remarks_placeholder: "e.g. Morning Pickup Shift",
        gps_notice_title: "GPS Tracking Notice:",
        gps_notice_detail: "Starting this trip will prompt your browser/phone for location access. Ensure device GPS is ON.",
        btn_start_trip: "Start Trip & Begin GPS Broadcasting",
        btn_initializing_trip: "Initializing Trip & GPS...",

        // Active Trip Card
        active_trip_controller: "Active Trip Controller",
        live_broadcasting: "Live Broadcasting",
        assigned_bus: "Assigned Bus",
        route: "Route",
        started_at: "Started At",
        btn_stop_trip: "Stop & Complete Trip",
        stop_trip_hint: "Clicking this will conclude GPS broadcasting and mark the bus as available for other drivers.",

        // GPS Telemetry Monitor
        gps_telemetry_monitor: "GPS Telemetry Monitor",
        disp_status_idle: "Idle",
        disp_status_acquiring: "Acquiring GPS Fix...",
        disp_status_transmitting: "Transmitting GPS",
        disp_status_denied: "GPS Inactive / Denied",
        disp_status_simulating: "Simulating Telemetry",
        latitude: "Latitude",
        longitude: "Longitude",
        speed: "Speed",
        accuracy: "Accuracy",
        gps_broadcast_log: "GPS Broadcast Log",
        points_sent_suffix: "Points Sent",
        gps_requesting_stream: "Requesting device GPS stream...",
        gps_standing_by: "No active trip. GPS telemetry sender is standing by.",
        gps_signal_warning: "GPS Signal Warning:",
        gps_error_default: "Device GPS is unavailable or access was denied.",

        // Presentation Simulator
        presentation_simulator: "Presentation Simulator",
        presentation_simulator_sub: "For testing when indoors or moving GPS hardware is not available",
        presentation_simulator_desc: "Simulate moving along the Shivamogga Sagar Road PESITM route to demonstrate live student map updates in front of evaluators.",
        btn_start_sim: "Start Presentation Simulation",
        btn_stop_sim: "Stop Simulation",
        sim_running_along: "Presentation simulation running along ",
        sim_paused: "Simulation paused. Waiting for real GPS or resume.",

        // Recent Trips History
        recent_history_title: "My Recent Journey History",
        last_5_trips: "Last 5 Trips",
        th_trip_id: "Trip ID",
        th_bus: "Bus",
        th_route: "Route",
        th_started: "Started",
        th_ended: "Ended",
        th_status: "Status",
        status_active: "Active",
        status_completed: "Completed",
        status_cancelled: "Cancelled",
        no_trips_found: "No trip records found for this driver profile.",

        // JS Alerts & Confirmations
        confirm_stop_trip: "Are you sure you want to stop this trip? This will end GPS broadcasting for this journey.",
        alert_select_bus_route: "Please select both a bus fleet and a route.",
        alert_network_error: "Network error communicating with server.",
        alert_stop_failure: "Network failure while stopping trip.",
        gps_not_supported: "Geolocation API is not supported by your browser or smartphone.",
        gps_permission_denied: "Location permission was denied. Please allow location access in your browser or phone settings.",
        gps_position_unavailable: "GPS location is unavailable. Ensure your phone’s Location/GPS toggle is turned ON.",
        gps_timeout: "GPS signal request timed out. Attempting to re-acquire fix...",
        gps_unknown_error: "An unknown GPS error occurred."
    },
    kn: {
        // Header & Profile
        app_title: "ಟ್ರಾನ್ಸಿಟ್-ಎಕ್ಸ್ - ರಿಯಲ್-ಟೈಮ್ ಬಸ್ ಟ್ರ್ಯಾಕಿಂಗ್",
        driver_console_title: "ಚಾಲಕರ ಕನ್ಸೋಲ್",
        driver_console_prefix: "ಚಾಲಕರ ನಿಯಂತ್ರಣ ಫಲಕ: ",
        license: "ಚಾಲನಾ ಪರವಾನಗಿ: ",
        phone: "ಮೊಬೈಲ್ ಸಂಖ್ಯೆ: ",
        experience: "ಅನುಭವ: ",
        years: "ವರ್ಷಗಳು",
        trip_in_progress: "ಪ್ರಯಾಣ ಪ್ರಗತಿಯಲ್ಲಿದೆ",
        off_duty: "ಕರ್ತವ್ಯದಿಂದ ಹೊರಗೆ / ಸಿದ್ಧ",
        language_switch_btn: "ಭಾಷೆ: ಕನ್ನಡ",
        lang_kannada: "ಕನ್ನಡ (Kannada)",
        lang_english: "English",

        // Language Modal
        select_lang_title: "ನಿಮ್ಮ ಭಾಷೆಯನ್ನು ಆಯ್ಕೆಮಾಡಿ / Select Your Language",
        select_lang_subtitle: "ಚಾಲಕರ ಕನ್ಸೋಲ್‌ಗಾಗಿ ನಿಮ್ಮ ಆದ್ಯತೆಯ ಭಾಷೆಯನ್ನು ಆಯ್ಕೆಮಾಡಿ. ಹೆಡರ್ ಬಟನ್‌ನಿಂದ ಇದನ್ನು ಯಾವುದೇ ಸಮಯದಲ್ಲಿ ಬದಲಾಯಿಸಬಹುದು.",
        select_lang_kannada_btn: "ಕನ್ನಡ (Kannada)",
        select_lang_english_btn: "English",

        // Start Journey Form
        start_new_journey: "ಹೊಸ ಪ್ರಯಾಣವನ್ನು ಪ್ರಾರಂಭಿಸಿ",
        start_journey_desc: "ಇಂದಿನ ಪ್ರಯಾಣಕ್ಕಾಗಿ ನಿಮಗೆ ನಿಯೋಜಿಸಲಾದ ಬಸ್ ಮತ್ತು ಮಾರ್ಗವನ್ನು ಆಯ್ಕೆಮಾಡಿ. ಬಸ್‌ಗಳನ್ನು ಡೈನಾಮಿಕ್ ಆಗಿ ನಿಗದಿಪಡಿಸಲಾಗಿದೆ.",
        select_bus_fleet: "ಬಸ್ ವಾಹನವನ್ನು ಆಯ್ಕೆಮಾಡಿ *",
        choose_bus_placeholder: "-- ಬಸ್ ಆಯ್ಕೆಮಾಡಿ --",
        select_route: "ಮಾರ್ಗವನ್ನು ಆಯ್ಕೆಮಾಡಿ *",
        choose_route_placeholder: "-- ಮಾರ್ಗ ಆಯ್ಕೆಮಾಡಿ --",
        journey_remarks: "ಪ್ರಯಾಣದ ಪಾಳಿ / ಟಿಪ್ಪಣಿಗಳು (ಐಚ್ಛಿಕ)",
        journey_remarks_placeholder: "ಉದಾ: ಬೆಳಗಿನ ಪಿಕಪ್ ಪಾಳಿ",
        gps_notice_title: "ಜಿಪಿಎಸ್ ಟ್ರ್ಯಾಕಿಂಗ್ ಸೂಚನೆ:",
        gps_notice_detail: "ಈ ಪ್ರಯಾಣವನ್ನು ಪ್ರಾರಂಭಿಸಿದರೆ ಮೊಬೈಲ್ ಸ್ಥಳ ಪ್ರವೇಶವನ್ನು ಕೇಳಲಾಗುತ್ತದೆ. ಫೋನ್ ಜಿಪಿಎಸ್ ಆನ್ ಆಗಿದೆಯೇ ಎಂದು ಖಚಿತಪಡಿಸಿಕೊಳ್ಳಿ.",
        btn_start_trip: "ಪ್ರಯಾಣ ಪ್ರಾರಂಭಿಸಿ ಮತ್ತು ಜಿಪಿಎಸ್ ಆರಂಭಿಸಿ",
        btn_initializing_trip: "ಪ್ರಯಾಣ ಮತ್ತು ಜಿಪಿಎಸ್ ಆರಂಭಿಸಲಾಗುತ್ತಿದೆ...",

        // Active Trip Card
        active_trip_controller: "ಸಕ್ರಿಯ ಪ್ರಯಾಣ ನಿಯಂತ್ರಕ",
        live_broadcasting: "ಲೈವ್ ಜಿಪಿಎಸ್ ಪ್ರಸಾರವಾಗುತ್ತಿದೆ",
        assigned_bus: "ನಿಯೋಜಿತ ಬಸ್",
        route: "ಮಾರ್ಗ",
        started_at: "ಪ್ರಾರಂಭದ ಸಮಯ",
        btn_stop_trip: "ಪ್ರಯಾಣವನ್ನು ನಿಲ್ಲಿಸಿ ಮತ್ತು ಪೂರ್ಣಗೊಳಿಸಿ",
        stop_trip_hint: "ಇದನ್ನು ಕ್ಲಿಕ್ ಮಾಡುವುದರಿಂದ ಜಿಪಿಎಸ್ ಪ್ರಸಾರವು ಮುಕ್ತಾಯಗೊಳ್ಳುತ್ತದೆ ಮತ್ತು ಬಸ್ ಇತರ ಚಾಲಕರಿಗೆ ಲಭ್ಯವಾಗುತ್ತದೆ.",

        // GPS Telemetry Monitor
        gps_telemetry_monitor: "ಜಿಪಿಎಸ್ ಟೆಲಿಮೆಟ್ರಿ ಮಾನಿಟರ್",
        disp_status_idle: "ನಿಷ್ಕ್ರಿಯ",
        disp_status_acquiring: "ಜಿಪಿಎಸ್ ಸಂಪರ್ಕ ಪಡೆಯಲಾಗುತ್ತಿದೆ...",
        disp_status_transmitting: "ಜಿಪಿಎಸ್ ಪ್ರಸಾರವಾಗುತ್ತಿದೆ",
        disp_status_denied: "ಜಿಪಿಎಸ್ ನಿಷ್ಕ್ರಿಯ / ನಿರಾಕರಿಸಲಾಗಿದೆ",
        disp_status_simulating: "ಟೆಲಿಮೆಟ್ರಿ ಸಿಮ್ಯುಲೇಶನ್",
        latitude: "ಅಕ್ಷಾಂಶ",
        longitude: "ರೇಖಾಂಶ",
        speed: "ವೇಗ",
        accuracy: "ನಿಖರತೆ",
        gps_broadcast_log: "ಜಿಪಿಎಸ್ ಪ್ರಸಾರ ಲಾಗ್",
        points_sent_suffix: "ಅಂಶಗಳು ಕಳುಹಿಸಲಾಗಿದೆ",
        gps_requesting_stream: "ಸಾಧನದ ಜಿಪಿಎಸ್ ಸ್ಟ್ರೀಮ್ ಪಡೆಯಲಾಗುತ್ತಿದೆ...",
        gps_standing_by: "ಯಾವುದೇ ಸಕ್ರಿಯ ಪ್ರಯಾಣವಿಲ್ಲ. ಜಿಪಿಎಸ್ ಕಾಯ್ದಿರಿಸಲಾಗಿದೆ.",
        gps_signal_warning: "ಜಿಪಿಎಸ್ ಸಿಗ್ನಲ್ ಎಚ್ಚರಿಕೆ:",
        gps_error_default: "ಸಾಧನದ ಜಿಪಿಎಸ್ ಲಭ್ಯವಿಲ್ಲ ಅಥವಾ ಅನುಮತಿ ನಿರಾಕರಿಸಲಾಗಿದೆ.",

        // Presentation Simulator
        presentation_simulator: "ಪ್ರೆಸೆಂಟೇಶನ್ ಸಿಮ್ಯುಲೇಟರ್",
        presentation_simulator_sub: "ಒಳಾಂಗಣ ಪರೀಕ್ಷೆಗೆ ಅಥವಾ ಲೈವ್ ಜಿಪಿಎಸ್ ಇಲ್ಲದಿದ್ದಾಗ ಡೆಮೊಗಾಗಿ",
        presentation_simulator_desc: "ವಿದ್ಯಾರ್ಥಿ ನಕ್ಷೆಯ ಲೈವ್ ಅಪ್‌ಡೇಟ್‌ಗಳನ್ನು ಪ್ರದರ್ಶಿಸಲು ಮಾರ್ಗದ ಚಲನೆಯನ್ನು ಸಿಮ್ಯುಲೇಟ್ ಮಾಡಿ.",
        btn_start_sim: "ಸಿಮ್ಯುಲೇಶನ್ ಪ್ರಾರಂಭಿಸಿ",
        btn_stop_sim: "ಸಿಮ್ಯುಲೇಶನ್ ನಿಲ್ಲಿಸಿ",
        sim_running_along: "ಪ್ರಸ್ತುತ ಸಿಮ್ಯುಲೇಶನ್ ಚಾಲನೆಯಲ್ಲಿದೆ: ",
        sim_paused: "ಸಿಮ್ಯುಲೇಶನ್ ವಿರಾಮಗೊಳಿಸಲಾಗಿದೆ. ಜಿಪಿಎಸ್‌ಗಾಗಿ ಕಾಯಲಾಗುತ್ತಿದೆ.",

        // Recent Trips History
        recent_history_title: "ನನ್ನ ಇತ್ತೀಚಿನ ಪ್ರಯಾಣದ ಇತಿಹಾಸ",
        last_5_trips: "ಕೊನೆಯ 5 ಪ್ರಯಾಣಗಳು",
        th_trip_id: "ಪ್ರಯಾಣ ಐಡಿ",
        th_bus: "ಬಸ್",
        th_route: "ಮಾರ್ಗ",
        th_started: "ಪ್ರಾರಂಭ",
        th_ended: "ಮುಕ್ತಾಯ",
        th_status: "ಸ್ಥಿತಿ",
        status_active: "ಸಕ್ರಿಯ",
        status_completed: "ಪೂರ್ಣಗೊಂಡಿದೆ",
        status_cancelled: "ರದ್ದುಮಾಡಲಾಗಿದೆ",
        no_trips_found: "ಈ ಚಾಲಕರಿಗೆ ಯಾವುದೇ ಪ್ರಯಾಣದ ದಾಖಲೆಗಳು ಕಂಡುಬಂದಿಲ್ಲ.",

        // JS Alerts & Confirmations
        confirm_stop_trip: "ನೀವು ಖಚಿತವಾಗಿ ಈ ಪ್ರಯಾಣವನ್ನು ನಿಲ್ಲಿಸಲು ಬಯಸುವಿರಾ? ಇದು ಈ ಪ್ರಯಾಣದ ಜಿಪಿಎಸ್ ಪ್ರಸಾರವನ್ನು ಮುಕ್ತಾಯಗೊಳಿಸುತ್ತದೆ.",
        alert_select_bus_route: "ದಯವಿಟ್ಟು ಬಸ್ ವಾಹನ ಮತ್ತು ಮಾರ್ಗ ಎರಡನ್ನೂ ಆಯ್ಕೆಮಾಡಿ.",
        alert_network_error: "ಸರ್ವರ್ ಸಂಪರ್ಕದಲ್ಲಿ ನೆಟ್‌ವರ್ಕ್ ದೋಷ ಕಂಡುಬಂದಿದೆ.",
        alert_stop_failure: "ಪ್ರಯಾಣವನ್ನು ನಿಲ್ಲಿಸುವಾಗ ನೆಟ್‌ವರ್ಕ್ ದೋಷ ಸಂಭವಿಸಿದೆ.",
        gps_not_supported: "ನಿಮ್ಮ ಬ್ರೌಸರ್ ಅಥವಾ ಸ್ಮಾರ್ಟ್‌ಫೋನ್‌ನಲ್ಲಿ ಜಿಪಿಎಸ್ ಲೊಕೇಶನ್ ಸೌಲಭ್ಯ ಬೆಂಬಲಿತವಾಗಿಲ್ಲ.",
        gps_permission_denied: "ಸ್ಥಳದ ಅನುಮತಿಯನ್ನು ನಿರಾಕರಿಸಲಾಗಿದೆ. ದಯವಿಟ್ಟು ನಿಮ್ಮ ಫೋನ್ ಅಥವಾ ಬ್ರೌಸರ್ ಸೆಟ್ಟಿಂಗ್‌ಗಳಲ್ಲಿ ಸ್ಥಳ ಪ್ರವೇಶವನ್ನು ಸಕ್ರಿಯಗೊಳಿಸಿ.",
        gps_position_unavailable: "ಜಿಪಿಎಸ್ ಸ್ಥಳ ಲಭ್ಯವಿಲ್ಲ. ನಿಮ್ಮ ಫೋನ್‌ನ ಜಿಪಿಎಸ್/ಲೊಕೇಶನ್ ಆನ್ ಆಗಿದೆಯೇ ಎಂದು ಖಚಿತಪಡಿಸಿಕೊಳ್ಳಿ.",
        gps_timeout: "ಜಿಪಿಎಸ್ ಸಿಗ್ನಲ್ ವಿನಂತಿ ಸಮಯ ಮೀರಿದೆ. ಮರು-ಸಂಪರ್ಕ ಪಡೆಯಲಾಗುತ್ತಿದೆ...",
        gps_unknown_error: "ಅಪರಿಚಿತ ಜಿಪಿಎಸ್ ದೋಷ ಸಂಭವಿಸಿದೆ."
    }
};

/**
 * Get current active language ('kn' or 'en')
 */
function getDriverLang() {
    return localStorage.getItem('driver_language') || 'kn'; // Defaults to Kannada for native driver comfort
}

/**
 * Translation lookup helper
 */
function t(key) {
    const lang = getDriverLang();
    const dict = DRIVER_TRANSLATIONS[lang] || DRIVER_TRANSLATIONS.en;
    return dict[key] !== undefined ? dict[key] : (DRIVER_TRANSLATIONS.en[key] || key);
}

/**
 * Set active language and apply across the entire Driver Console
 */
function setDriverLang(lang) {
    if (lang !== 'kn' && lang !== 'en') lang = 'kn';
    localStorage.setItem('driver_language', lang);

    // Apply class to body for font family and typography scaling
    if (lang === 'kn') {
        document.body.classList.add('lang-kannada');
    } else {
        document.body.classList.remove('lang-kannada');
    }

    // Update all elements with data-i18n
    const elements = document.querySelectorAll('[data-i18n]');
    elements.forEach(el => {
        const key = el.getAttribute('data-i18n');
        const translated = t(key);
        if (translated) {
            if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') {
                el.placeholder = translated;
            } else {
                el.innerText = translated;
            }
        }
    });

    // Update placeholders
    const placeholders = document.querySelectorAll('[data-i18n-placeholder]');
    placeholders.forEach(el => {
        const key = el.getAttribute('data-i18n-placeholder');
        const translated = t(key);
        if (translated) el.placeholder = translated;
    });

    // Update title attributes
    const titles = document.querySelectorAll('[data-i18n-title]');
    titles.forEach(el => {
        const key = el.getAttribute('data-i18n-title');
        const translated = t(key);
        if (translated) el.title = translated;
    });

    // Update Language Toggle Button text
    const langToggleBtn = document.getElementById('driverLangToggleBtn');
    if (langToggleBtn) {
        langToggleBtn.innerHTML = (lang === 'kn') 
            ? '<i class="fa-solid fa-globe"></i> ಭಾಷೆ: <strong>ಕನ್ನಡ</strong>' 
            : '<i class="fa-solid fa-globe"></i> Language: <strong>English</strong>';
    }

    // Update select dropdown initial disabled options
    const selectBus = document.getElementById('selectBus');
    if (selectBus && selectBus.options.length > 0) {
        selectBus.options[0].text = t('choose_bus_placeholder');
    }

    const selectRoute = document.getElementById('selectRoute');
    if (selectRoute && selectRoute.options.length > 0) {
        selectRoute.options[0].text = t('choose_route_placeholder');
    }

    // Update points sent badge text if exists
    const pointsElem = document.getElementById('dispPointsCount');
    if (pointsElem && window.pointsSentCount !== undefined) {
        pointsElem.innerText = `${window.pointsSentCount} ${t('points_sent_suffix')}`;
    }

    // Close language selection modal if open
    hideLanguageModal();
}

/**
 * Toggle between Kannada and English
 */
function toggleDriverLanguage() {
    const current = getDriverLang();
    const next = current === 'kn' ? 'en' : 'kn';
    setDriverLang(next);
}

/**
 * Show First-Time Language Selection Modal
 */
function showLanguageModal() {
    let modal = document.getElementById('driverLanguageModal');
    if (!modal) {
        createLanguageModal();
        modal = document.getElementById('driverLanguageModal');
    }
    if (modal) {
        modal.style.display = 'flex';
    }
}

/**
 * Hide Language Selection Modal
 */
function hideLanguageModal() {
    const modal = document.getElementById('driverLanguageModal');
    if (modal) {
        modal.style.display = 'none';
    }
}

/**
 * Create Language Modal dynamically
 */
function createLanguageModal() {
    const existing = document.getElementById('driverLanguageModal');
    if (existing) return;

    const modal = document.createElement('div');
    modal.id = 'driverLanguageModal';
    modal.className = 'driver-lang-modal-overlay';
    modal.innerHTML = `
        <div class="driver-lang-modal-card">
            <div class="lang-modal-icon">
                <i class="fa-solid fa-language"></i>
            </div>
            <h2 class="lang-modal-title">ನಿಮ್ಮ ಭಾಷೆಯನ್ನು ಆಯ್ಕೆಮಾಡಿ<br><small style="font-size: 1.1rem; color: #64748b;">Select Your Language</small></h2>
            <p class="lang-modal-desc">
                ಚಾಲಕರ ಕನ್ಸೋಲ್‌ಗಾಗಿ ನಿಮ್ಮ ಆದ್ಯತೆಯ ಭಾಷೆಯನ್ನು ಆಯ್ಕೆಮಾಡಿ.<br>
                <em>Choose your preferred language for the Driver Console.</em>
            </p>
            <div class="lang-modal-buttons">
                <button type="button" class="btn-lang-choice btn-lang-kannada" onclick="setDriverLang('kn')">
                    <span class="lang-main">ಕನ್ನಡ</span>
                    <span class="lang-sub">Kannada</span>
                    <i class="fa-solid fa-check-circle lang-check-icon"></i>
                </button>
                <button type="button" class="btn-lang-choice btn-lang-english" onclick="setDriverLang('en')">
                    <span class="lang-main">English</span>
                    <span class="lang-sub">ಇಂಗ್ಲಿಷ್</span>
                    <i class="fa-solid fa-check-circle lang-check-icon"></i>
                </button>
            </div>
            <p class="lang-modal-note">
                <i class="fa-solid fa-circle-info"></i> ನೀವು ಇದನ್ನು ನಂತರ ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಿಂದ ಬದಲಾಯಿಸಬಹುದು / You can change this later from settings.
            </p>
        </div>
    `;
    document.body.appendChild(modal);
}

// Auto-initialize language state when script loads
document.addEventListener('DOMContentLoaded', () => {
    const hasChosen = localStorage.getItem('driver_language');
    if (!hasChosen) {
        // First visit -> Show bilingual language choice modal
        showLanguageModal();
        setDriverLang('kn'); // Default to Kannada
    } else {
        setDriverLang(hasChosen);
    }
});

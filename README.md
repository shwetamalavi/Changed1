# TRANSITX-Real-Time bus Tracking and ETA System - PESITM Shimoga Bus Tracking System

A full-stack, real-time web application built with **Java (Spring Boot)**, **MySQL**, and **Leaflet.js / OpenStreetMap** specifically configured for **PES Institute of Technology and Management (PESITM), Shivamogga (Shimoga), Karnataka** to solve the daily transit problem for college students tracking their campus buses along Sagar Main Road (NH-206).

---

## 1. Project Overview

Students frequently encounter uncertainty regarding the arrival time and current location of their college buses. Traditionally, this results in phone calls to drivers, chaotic WhatsApp group messages, or waiting needlessly at bus stops in extreme weather or traffic.

**"Where is my PESIT Bus?"** provides a centralized, real-time tracking web portal:
- **Location**: PESITM Campus, Sagar Road, Kotegangoor, Shivamogga, Karnataka 577204 (`13.9615° N, 75.5082° E`).
- **Students** view live bus locations moving on an OpenStreetMap, see upcoming stops in sequential order across Shivamogga (KSRTC Stand, Gopi Circle, Alkola, Navule, Kotegangoor, PESITM Gate), and obtain approximate arrival times (ETA).
- **Drivers** log in from any smartphone browser, pick their assigned bus (`KA-14-PES-*`) and route dynamically for that day, and stream real GPS telemetry using the HTML5 Geolocation API (`navigator.geolocation.watchPosition`).
- **Administrators** monitor fleet operations, manage buses, drivers, routes, stops, and active trips via a centralized dashboard.

---

## 2. Technology Stack

| Layer | Technology | Purpose |
| :--- | :--- | :--- |
| **Backend** | **Java (Spring Boot 4)** | Robust REST API endpoints, session authentication, business logic |
| **Database** | **MySQL 8.0** | 8 normalized relational tables with foreign keys and cascading rules |
| **Database Pool** | **HikariCP + Spring JdbcTemplate** | High-performance connection pooling and secure parameterized queries |
| **Frontend UI** | **HTML5, CSS3, JavaScript (ES6+)** | Mobile-first responsive UI, custom CSS variables, cards and badges |
| **Map Engine** | **Leaflet.js + OpenStreetMap** | Free, open-source tile rendering (Zero API key / billing dependency) |
| **GPS Sensor** | **W3C Geolocation API** | Smartphone GPS hardware access via `navigator.geolocation` |
| **Mathematics** | **Haversine Great-Circle Formula** | Accurate spherical distance and approximate ETA estimation |

---

## 3. System Architecture

```
                    +--------------------------------------------+
                    |           Driver's Smartphone              |
                    |     (HTML5 Geolocation API / GPS)          |
                    +---------------------+----------------------+
                                          |
                        HTTP POST Telemetry (Lat, Lon, Speed)
                                          |
                                          v
+--------------------------------------------------------------------------------+
|                         Java Spring Boot Backend (:5000)                       |
|                                                                                |
|  [AuthController]      [StudentController]     [DriverController]              |
|  [AdminController]     [ApiController]         [Security / Session Filter]     |
|                                                                                |
|  [HaversineService]    -> Distance calculation, ETA, and Stale Detection       |
|  [PasswordService]     -> BCrypt cryptographic password hashing                |
|  [JdbcTemplate DAOs]   -> UserDao, BusDao, DriverDao, RouteDao, TripDao        |
+----------------------------------------+---------------------------------------+
                                         |
                            HikariCP Connection Pool
                                         |
                                         v
+--------------------------------------------------------------------------------+
|                           MySQL Database 8.0                                   |
|                      (DB: college_bus_tracker)                                 |
|                                                                                |
|  * users           * students         * drivers         * buses                |
|  * routes          * bus_stops        * trips           * bus_locations        |
+----------------------------------------+---------------------------------------+
                                         |
                       JSON API Polling & Telemetry Stream
                                         |
                                         v
                    +--------------------+-----------------------+
                    |            Student Dashboard               |
                    |     (Leaflet.js + OpenStreetMap Live View) |
                    +--------------------------------------------+
```

---

## 4. Database Schema Design (8 Normalized Tables)

1. **`users`**: Central authentication table for all 3 roles (`student`, `driver`, `admin`).
2. **`students`**: Student academic profile (USN/Roll number, department, phone).
3. **`drivers`**: Driver details (License number, phone, experience, status).
4. **`buses`**: Fleet records (Bus registration plate, fleet name, capacity, status).
5. **`routes`**: Predefined routes (Route name, source, destination, total distance).
6. **`bus_stops`**: Ordered sequence of stops per route with exact latitude and longitude (`DECIMAL(10,8)`).
7. **`trips`**: Dynamic journey binding table (`bus_id`, `driver_id`, `route_id`, `start_time`, `end_time`, `status`).
8. **`bus_locations`**: Time-series GPS telemetry points recorded from driver smartphones.

---

## 5. Core Algorithmic Implementation

### A. Haversine Distance Calculation
Because the Earth is an oblate spheroid, calculating straight-line distance on a flat plane (Euclidean) produces severe distortion over geographic coordinates. The Haversine formula computes great-circle distance:

$$\Delta\phi = \phi_2 - \phi_1, \quad \Delta\lambda = \lambda_2 - \lambda_1$$
$$a = \sin^2\left(\frac{\Delta\phi}{2}\right) + \cos(\phi_1)\cos(\phi_2)\sin^2\left(\frac{\Delta\lambda}{2}\right)$$
$$c = 2 \cdot \text{atan2}\left(\sqrt{a}, \sqrt{1-a}\right)$$
$$d = R \cdot c \quad (R = 6371 \text{ km})$$

Implemented in [HaversineService.java](file:///c:/Users/shwet/OneDrive/Documents/Mini_Project/src/main/java/edu/pesit/bustracker/service/HaversineService.java).

### B. Approximate ETA Estimation
$$\text{Time (hours)} = \frac{\text{Distance (km)}}{\text{Configured Average Bus Speed (30 km/h)}}$$
$$\text{ETA (minutes)} = \text{Time (hours)} \times 60$$

Clearly labeled in the user interface as **"Approximate ETA"** to account for traffic fluctuations.

### C. GPS Failure & Offline Edge Case Handling
1. **Permission Denied**: If a driver rejects the browser location prompt, `onLocationError` intercepts `PERMISSION_DENIED` and displays clear instructions to enable permissions.
2. **Device GPS Switched Off**: Intercepts `POSITION_UNAVAILABLE` and alerts the driver.
3. **Stale Coordinates (> 5 mins)**: If network drops or the driver app is closed, the system never invents fake locations; it displays the **last known coordinates**, flags the telemetry as stale, and displays: *"Last location received X minutes ago"*.

---

## 6. How to Run the Application

### Prerequisites
- **Java JDK 17+** (JDK 21 or 26 recommended)
- **MySQL Server 8.0** running on `localhost:3306`

### 1-Click Launch (Windows)
Double-click `run_java_app.bat` in the project root:
```cmd
run_java_app.bat
```
Or run directly from PowerShell / Terminal:
```powershell
.\mvnw.cmd spring-boot:run
```

Once started, open your browser and navigate to:
**`http://localhost:5000`**

---

## 7. Pre-Seeded Demo Accounts for College Presentation

| Role | Username | Password | Purpose |
| :--- | :--- | :--- | :--- |
| **Admin** | `admin` | `admin123` | Fleet, driver, route CRUD & live trip monitor |
| **Driver 1** | `driver1` | `driver123` | Start trip, stream GPS, stop trip |
| **Driver 2** | `driver2` | `driver123` | Multi-driver testing |
| **Student 1** | `student1` | `student123` | Live Leaflet map, route timeline & ETA |

> **Viva / Presentation Tip**: The login screen features **1-Click Demo Buttons** (`Student`, `Driver`, `Admin`) that auto-fill credentials for quick demonstration during college evaluations.

---

## 8. REST API Documentation

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/api/buses` | List all college buses with operational status |
| `GET` | `/api/buses/{id}` | Get specific bus fleet metadata |
| `GET` | `/api/buses/{id}/location` | Latest real-time GPS coordinates, speed, and time-ago |
| `GET` | `/api/buses/{id}/stops` | Sequential stops for the bus's active route |
| `GET` | `/api/routes` | All predefined routes and their sequenced stops |
| `GET` | `/api/eta?bus_id={b}&stop_id={s}` | Haversine distance and approximate ETA |
| `POST` | `/driver/start-trip` | Dynamic assignment of bus + route to driver |
| `POST` | `/driver/update-location` | Ingestion endpoint for smartphone GPS stream |
| `POST` | `/driver/stop-trip` | Conclude journey and mark bus idle |

---

## 9. CSE Viva & Technical Interview Questions

**Q1: Why did you choose OpenStreetMap and Leaflet.js over Google Maps?**
*Answer*: Google Maps JavaScript API requires a paid Google Cloud billing account, credit card verification, and API key restrictions. Leaflet.js with OpenStreetMap is lightweight (38 KB), completely free, open-source, and provides identical markers, polyline routing, and tile rendering without quota limitations.

**Q2: Why do you not permanently assign one driver to one bus in the database?**
*Answer*: In real-world college fleet operations, drivers take leaves, buses undergo mechanical maintenance, and routes shift. By creating an associative `trips` table that links `driver_id`, `bus_id`, and `route_id` dynamically at journey start, the system avoids data redundancy and allows dynamic daily reallocation.

**Q3: How does the driver's phone communicate GPS without an OBD-II hardware GPS tracker?**
*Answer*: The driver opens the web application on their phone browser (Chrome/Safari). The HTML5 `navigator.geolocation.watchPosition` method taps directly into the smartphone's built-in GNSS/GPS hardware chip, broadcasting latitude and longitude to the Spring Boot REST API every 3 to 5 seconds.

**Q4: How does Spring Boot ensure database connection scalability under concurrent student polling?**
*Answer*: The backend employs the **HikariCP** connection pool configured in `application.properties`. Instead of opening and closing costly TCP handshakes on every 5-second polling request from students, HikariCP maintains a pool of pre-established MySQL connections, achieving sub-millisecond query execution.

package edu.pesit.bustracker.config;

import edu.pesit.bustracker.service.PasswordService;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

@Component
public class DataSeeder implements CommandLineRunner {

    private final JdbcTemplate jdbcTemplate;
    private final PasswordService passwordService;

    public DataSeeder(JdbcTemplate jdbcTemplate, PasswordService passwordService) {
        this.jdbcTemplate = jdbcTemplate;
        this.passwordService = passwordService;
    }

    @Override
    public void run(String... args) {
        System.out.println("====================================================================");
        System.out.println("  Checking PESITM Shimoga Bus Tracking System Database...");
        System.out.println("====================================================================");

        try {
            Integer userCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class);

            if (userCount == null || userCount == 0) {
                System.out.println("[Seeder] Database empty. Populating default PESITM Shimoga data...");
                seedAllData();
                System.out.println("[Seeder] Database seeding completed successfully!");
            } else {
                System.out.println("[Seeder] Database already contains " + userCount + " users.");
                // Ensure passwords use standard BCrypt
                updatePasswordsToBcrypt();

                // Check if old Bangalore coordinates exist and upgrade to PESITM Shimoga
                checkAndUpgradeToPesitmShimoga();
            }

            // Always run School & PU module migration and default seeding
            migrateAndSeedSchoolPuData();
        } catch (Exception e) {
            System.err.println("[Seeder Error]: " + e.getMessage());
        }
    }

    private void updatePasswordsToBcrypt() {
        String adminHash = passwordService.hashPassword("admin123");
        String driverHash = passwordService.hashPassword("driver123");
        String studentHash = passwordService.hashPassword("student123");

        jdbcTemplate.update("UPDATE users SET password_hash = ? WHERE username = 'admin' AND password_hash NOT LIKE '$2%'", adminHash);
        jdbcTemplate.update("UPDATE users SET password_hash = ? WHERE username LIKE 'driver%' AND password_hash NOT LIKE '$2%'", driverHash);
        jdbcTemplate.update("UPDATE users SET password_hash = ? WHERE username LIKE 'student%' AND password_hash NOT LIKE '$2%'", studentHash);
    }

    private void checkAndUpgradeToPesitmShimoga() {
        try {
            // Check if any stop is below latitude 13.05 (which indicates Bangalore ~12.9; Tiptur is ~13.22)
            Integer oldStopsCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bus_stops WHERE latitude < 13.05000000", Integer.class
            );

            if (oldStopsCount != null && oldStopsCount > 0) {
                System.out.println("[Seeder] Detected older routes/stops. Migrating to PESITM Shivamogga coordinates...");
                migrateFleetAndRoutesToShimoga();
                System.out.println("[Seeder] PESITM Shivamogga migration finished successfully!");
            }
        } catch (Exception e) {
            System.err.println("[Seeder Migration Notice]: " + e.getMessage());
        }
    }

    private void migrateFleetAndRoutesToShimoga() {
        // Clear old locations and trips
        jdbcTemplate.update("DELETE FROM bus_locations");
        jdbcTemplate.update("DELETE FROM trips");
        jdbcTemplate.update("DELETE FROM bus_stops");
        jdbcTemplate.update("DELETE FROM routes");
        jdbcTemplate.update("DELETE FROM buses");

        // Seed Shivamogga buses
        seedBuses();

        // Seed Shivamogga routes & stops
        seedRoutesAndStops();
    }

    private void seedAllData() {
        String adminHash = passwordService.hashPassword("admin123");
        String driverHash = passwordService.hashPassword("driver123");
        String studentHash = passwordService.hashPassword("student123");

        // 1. Admin
        jdbcTemplate.update(
            "INSERT INTO users (username, email, password_hash, full_name, role) VALUES (?, ?, ?, ?, 'admin')",
            "admin", "admin@pesitm.edu", adminHash, "System Administrator"
        );

        // 2. Drivers
        insertDriver("driver1", "ramesh@pesitm.edu", driverHash, "Ramesh Kumar", "DL-KA-14-2018-9988", "9876543210", 8);
        insertDriver("driver2", "suresh@pesitm.edu", driverHash, "Suresh Gowda", "DL-KA-14-2016-4422", "9876543211", 10);
        insertDriver("driver3", "manjunath@pesitm.edu", driverHash, "Manjunath Swamy", "DL-KA-14-2020-1133", "9876543212", 5);
        insertDriver("driver4", "praveen@pesitm.edu", driverHash, "Praveen Kumar (Tiptur Line)", "DL-KA-14-2019-7755", "9876543213", 7);

        // 3. Students
        insertStudent("student1", "aditya@pesitm.edu", studentHash, "Aditya Rao", "PESITM22CS001", "Computer Science", "9123456780");
        insertStudent("student2", "pooja@pesitm.edu", studentHash, "Pooja Hegde", "PESITM22CS045", "Computer Science", "9123456781");

        // 4. Buses
        seedBuses();

        // 5. Routes and Stops
        seedRoutesAndStops();
    }

    private void seedBuses() {
        jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status) VALUES (?, ?, ?, ?, ?)",
                1, "KA-14-PES-101", "PESITM Sagar Road Express 01", 55, "active");
        jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status) VALUES (?, ?, ?, ?, ?)",
                2, "KA-14-PES-102", "PESITM Vinobhanagar Shuttle 02", 50, "active");
        jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status) VALUES (?, ?, ?, ?, ?)",
                3, "KA-14-PES-103", "PESITM Station Line 03", 45, "active");
        jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status) VALUES (?, ?, ?, ?, ?)",
                4, "KA-14-PES-104", "PESITM Vidyanagar Line 04", 50, "active");
        jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status) VALUES (?, ?, ?, ?, ?)",
                5, "KA-14-PES-105", "PESITM Bhadravathi Express 05", 55, "active");
        jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status) VALUES (?, ?, ?, ?, ?)",
                6, "KA-14-PES-106", "PESITM Tiptur Express 06", 55, "active");
        jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status) VALUES (?, ?, ?, ?, ?)",
                10, "KA-14-PES-110", "PESITM Old Town Express 10", 55, "active");
    }

    private void seedRoutesAndStops() {
        // Route 1: Shivamogga KSRTC Bus Stand to PESITM Campus (Sagar Road)
        insertRouteAndStops(
            1, "Route 1: Shivamogga KSRTC to PESITM Campus", "Shivamogga KSRTC Central Stand", "PESITM Campus, Sagar Road",
            "Major transit route through central Shivamogga via Gopi Circle, Durgigudi, Alkola, and Navule to PESITM", 11.50,
            new Object[][]{
                {"Shivamogga KSRTC Central Stand", 13.92899000, 75.56806000, 1},
                {"Gopi Circle (Nehru Road)", 13.93500000, 75.57150000, 2},
                {"Mahaveer Circle (Durgigudi)", 13.93280000, 75.56300000, 3},
                {"Alkola Circle (Sagar Road)", 13.94740000, 75.54330000, 4},
                {"Navule Bypass / Ring Road Junction", 13.95110000, 75.53500000, 5},
                {"Kotegangoor Post", 13.95750000, 75.51950000, 6},
                {"PESITM Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000, 7}
            }
        );

        // Route 2: Shivamogga Town Railway Station to PESITM Campus
        insertRouteAndStops(
            2, "Route 2: Railway Station to PESITM Campus", "Shivamogga Town Railway Station (SMET)", "PESITM Campus, Sagar Road",
            "Direct connectivity from Shivamogga Town Railway Station via Vinobhanagar and APMC Yard", 12.20,
            new Object[][]{
                {"Shivamogga Town Railway Station", 13.94380000, 75.58360000, 1},
                {"Vinobhanagar Main Road", 13.94920000, 75.55920000, 2},
                {"APMC Market Yard (Sagar Road)", 13.94091000, 75.54996000, 3},
                {"Alkola Circle", 13.94740000, 75.54330000, 4},
                {"Navule Gate", 13.95110000, 75.53500000, 5},
                {"PESITM Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000, 6}
            }
        );

        // Route 3: Vidyanagar to PESITM Campus
        insertRouteAndStops(
            3, "Route 3: Vidyanagar to PESITM Campus", "Vidyanagar B.H. Road", "PESITM Campus, Sagar Road",
            "Southern Shivamogga residential corridor via Vidyanagar and Savalanga Road junction to PESITM", 13.80,
            new Object[][]{
                {"Vidyanagar B.H. Road", 13.91200000, 75.57800000, 1},
                {"Shivamogga KSRTC Central Stand", 13.92899000, 75.56806000, 2},
                {"Gopi Circle", 13.93500000, 75.57150000, 3},
                {"Alkola Circle", 13.94740000, 75.54330000, 4},
                {"Kotegangoor Post", 13.95750000, 75.51950000, 5},
                {"PESITM Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000, 6}
            }
        );

        // Route 4: Arenakoppa to PESITM Campus
        insertRouteAndStops(
            4, "Route 4: Arenakoppa to PESITM Campus", "Arenakoppa (Ayanur NH-206)", "PESITM Campus, Sagar Road",
            "Northern transit corridor connecting Arenakoppa and Ayanur via Sagar Road (NH-206) to PESITM Campus", 14.20,
            new Object[][]{
                {"Arenakoppa", 14.04736710, 75.45545960, 1},
                {"Ayanur Bus Stand (NH-206)", 14.01520000, 75.45230000, 2},
                {"Haramaghatta Cross (Sagar Road)", 13.99180000, 75.47820000, 3},
                {"Navule Bypass Junction", 13.97200000, 75.49800000, 4},
                {"PESITM Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000, 5}
            }
        );

        // Route 5: Bhadravathi to PESITM Campus
        insertRouteAndStops(
            5, "Route 5: Bhadravathi to PESITM Campus", "Bhadravathi (B.H. Road)", "PESITM Campus, Sagar Road",
            "Major inter-city corridor connecting Bhadravathi industrial town via B.H. Road (NH-69) and Sagar Road (NH-206) to PESITM Campus", 26.50,
            new Object[][]{
                {"Bhadravathi (Hutha Colony / B.H. Road)", 13.85268500, 75.71487280, 1},
                {"Bhadravathi KSRTC Bus Stand", 13.84350000, 75.70320000, 2},
                {"Nidige Industrial Area Cross", 13.88200000, 75.64200000, 3},
                {"Vidyanagar Junction (B.H. Road)", 13.91200000, 75.57800000, 4},
                {"Gopi Circle (Nehru Road)", 13.93500000, 75.57150000, 5},
                {"Alkola Circle (Sagar Road)", 13.94740000, 75.54330000, 6},
                {"Navule Bypass Junction", 13.95110000, 75.53500000, 7},
                {"PESITM Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000, 8}
            }
        );

        // Route 6: Tiptur to PESITM Campus (Coordinates 13°13'21.0"N 76°30'33.3"E)
        insertRouteAndStops(
            6, "Route 6: Tiptur to PESITM Campus", "Tiptur (Manchenahalli Cross)", "PESITM Campus, Sagar Road",
            "Southern highway corridor from Tiptur (13°13'21.0\"N 76°30'33.3\"E) via Arsikere, Kadur, Tarikere, and Bhadravathi to PESITM Campus", 118.50,
            new Object[][]{
                {"Tiptur (Manchenahalli Cross - 13°13'21.0\"N 76°30'33.3\"E)", 13.22250830, 76.50924000, 1},
                {"Tiptur KSRTC Bus Stand (B.H. Road)", 13.25620000, 76.47850000, 2},
                {"Arsikere KSRTC Bus Stand", 13.31300000, 76.25700000, 3},
                {"Banavara Junction (NH-69)", 13.41500000, 76.16800000, 4},
                {"Kadur KSRTC Bus Stand", 13.55300000, 76.01200000, 5},
                {"Birur Junction (B.H. Road)", 13.60800000, 75.97200000, 6},
                {"Tarikere Town Bus Stand", 13.71200000, 75.81500000, 7},
                {"Bhadravathi (Hutha Colony / B.H. Road)", 13.85268500, 75.71487280, 8},
                {"Bhadravathi KSRTC Bus Stand", 13.84350000, 75.70320000, 9},
                {"Nidige Industrial Area Cross", 13.88200000, 75.64200000, 10},
                {"Vidyanagar Junction (Shivamogga)", 13.91200000, 75.57800000, 11},
                {"Gopi Circle (Nehru Road)", 13.93500000, 75.57150000, 12},
                {"Alkola Circle (Sagar Road)", 13.94740000, 75.54330000, 13},
                {"Navule Bypass / Ring Road Junction", 13.95110000, 75.53500000, 14},
                {"Kotegangoor Post", 13.95750000, 75.51950000, 15},
                {"PESITM Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000, 16}
            }
        );
    }

    private void insertDriver(String username, String email, String passwordHash, String fullName, String license, String phone, int exp) {
        jdbcTemplate.update("INSERT INTO users (username, email, password_hash, full_name, role) VALUES (?, ?, ?, ?, 'driver')", username, email, passwordHash, fullName);
        Integer userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Integer.class, username);
        jdbcTemplate.update("INSERT INTO drivers (user_id, license_number, phone, experience_years, status) VALUES (?, ?, ?, ?, 'available')", userId, license, phone, exp);
    }

    private void insertStudent(String username, String email, String passwordHash, String fullName, String rollNo, String dept, String phone) {
        jdbcTemplate.update("INSERT INTO users (username, email, password_hash, full_name, role) VALUES (?, ?, ?, ?, 'student')", username, email, passwordHash, fullName);
        Integer userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Integer.class, username);
        jdbcTemplate.update("INSERT INTO students (user_id, roll_number, department, phone) VALUES (?, ?, ?, ?)", userId, rollNo, dept, phone);
    }

    private void insertRouteAndStops(int routeId, String name, String src, String dest, String desc, double dist, Object[][] stops) {
        jdbcTemplate.update("INSERT INTO routes (id, route_name, source, destination, description, total_distance_km) VALUES (?, ?, ?, ?, ?, ?)",
                routeId, name, src, dest, desc, BigDecimal.valueOf(dist));

        for (Object[] stop : stops) {
            jdbcTemplate.update("INSERT INTO bus_stops (route_id, stop_name, latitude, longitude, stop_order) VALUES (?, ?, ?, ?, ?)",
                    routeId, stop[0], BigDecimal.valueOf((Double) stop[1]), BigDecimal.valueOf((Double) stop[2]), stop[3]);
        }
    }

    private void migrateAndSeedSchoolPuData() {
        System.out.println("[Seeder] Verifying School & PU Bus module schema and initial data...");
        try {
            // 1. Allow 'parent' and 'super_admin' roles in users table
            try {
                jdbcTemplate.execute("ALTER TABLE users MODIFY COLUMN role ENUM('student', 'driver', 'admin', 'parent', 'super_admin') NOT NULL");
            } catch (Exception e) {
                System.out.println("[Migration] Note on users role: " + e.getMessage());
            }

            // 2. Add category to buses table
            try {
                Integer hasBusCat = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'buses' AND COLUMN_NAME = 'category'",
                    Integer.class
                );
                if (hasBusCat == null || hasBusCat == 0) {
                    jdbcTemplate.execute("ALTER TABLE buses ADD COLUMN category ENUM('college', 'school', 'pu') NOT NULL DEFAULT 'college'");
                    System.out.println("[Migration] Added category column to buses table.");
                }
            } catch (Exception e) {
                System.out.println("[Migration] Note on buses category: " + e.getMessage());
            }

            // 3. Add category to routes table
            try {
                Integer hasRouteCat = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'routes' AND COLUMN_NAME = 'category'",
                    Integer.class
                );
                if (hasRouteCat == null || hasRouteCat == 0) {
                    jdbcTemplate.execute("ALTER TABLE routes ADD COLUMN category ENUM('college', 'school', 'pu') NOT NULL DEFAULT 'college'");
                    System.out.println("[Migration] Added category column to routes table.");
                }
            } catch (Exception e) {
                System.out.println("[Migration] Note on routes category: " + e.getMessage());
            }

            // 4. Add category, grade_or_class, section to students table
            try {
                Integer hasStudentCat = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'students' AND COLUMN_NAME = 'category'",
                    Integer.class
                );
                if (hasStudentCat == null || hasStudentCat == 0) {
                    jdbcTemplate.execute("ALTER TABLE students ADD COLUMN category ENUM('college', 'school', 'pu') NOT NULL DEFAULT 'college'");
                    jdbcTemplate.execute("ALTER TABLE students ADD COLUMN grade_or_class VARCHAR(50) DEFAULT NULL");
                    jdbcTemplate.execute("ALTER TABLE students ADD COLUMN section VARCHAR(20) DEFAULT NULL");
                    System.out.println("[Migration] Added category, grade_or_class, and section columns to students table.");
                }
            } catch (Exception e) {
                System.out.println("[Migration] Note on students columns: " + e.getMessage());
            }

            // 5. Create parents table
            jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS parents (
                    id INT AUTO_INCREMENT PRIMARY KEY,
                    user_id INT NOT NULL UNIQUE,
                    phone VARCHAR(20) NOT NULL,
                    address VARCHAR(255),
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    CONSTRAINT fk_parent_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
            """);

            // 6. Create parent_student_map table
            jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS parent_student_map (
                    id INT AUTO_INCREMENT PRIMARY KEY,
                    parent_id INT NOT NULL,
                    student_id INT NOT NULL,
                    relationship VARCHAR(50) DEFAULT 'Parent',
                    assigned_bus_id INT NULL,
                    assigned_route_id INT NULL,
                    pickup_stop_id INT NULL,
                    drop_stop_id INT NULL,
                    pickup_time VARCHAR(20) DEFAULT '07:45 AM',
                    drop_time VARCHAR(20) DEFAULT '04:15 PM',
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    CONSTRAINT fk_map_parent FOREIGN KEY (parent_id) REFERENCES parents(id) ON DELETE CASCADE,
                    CONSTRAINT fk_map_student FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
                    CONSTRAINT fk_map_bus FOREIGN KEY (assigned_bus_id) REFERENCES buses(id) ON DELETE SET NULL,
                    CONSTRAINT fk_map_route FOREIGN KEY (assigned_route_id) REFERENCES routes(id) ON DELETE SET NULL,
                    CONSTRAINT fk_map_pstop FOREIGN KEY (pickup_stop_id) REFERENCES bus_stops(id) ON DELETE SET NULL,
                    CONSTRAINT fk_map_dstop FOREIGN KEY (drop_stop_id) REFERENCES bus_stops(id) ON DELETE SET NULL
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
            """);

            // 7. Seed School & PU Buses if not present
            Integer schBusCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM buses WHERE category IN ('school', 'pu')", Integer.class);
            if (schBusCount == null || schBusCount == 0) {
                System.out.println("[Seeder] Populating default School & PU Buses...");
                jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status, category) VALUES (?, ?, ?, ?, ?, ?)",
                        101, "KA-14-SCH-201", "PES Vidya Mandir School Bus 01", 40, "active", "school");
                jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status, category) VALUES (?, ?, ?, ?, ?, ?)",
                        102, "KA-14-PU-301", "PES PU College Express 01", 45, "active", "pu");
            }

            // 8. Seed School & PU Drivers if not present
            Integer schDriverCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE username IN ('schooldriver', 'pudriver')", Integer.class);
            if (schDriverCount == null || schDriverCount == 0) {
                System.out.println("[Seeder] Populating default School & PU Drivers...");
                String driverHash = passwordService.hashPassword("driver123");
                insertDriver("schooldriver", "schooldriver@pesitm.edu", driverHash, "Raghavendra K", "DL-KA-14-2017-5511", "9845123401", 9);
                insertDriver("pudriver", "pudriver@pesitm.edu", driverHash, "Basavaraj Patil", "DL-KA-14-2015-8822", "9845123402", 12);
            }

            // 9. Seed School & PU Routes & Stops if not present
            Integer schRouteCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM routes WHERE category IN ('school', 'pu')", Integer.class);
            if (schRouteCount == null || schRouteCount == 0) {
                System.out.println("[Seeder] Populating default School & PU Routes...");
                insertRouteAndStopsWithCategory(
                    101, "School Route 1: Gopala Extension to PES Campus", "Gopala Krishna Temple", "PES Campus, Sagar Road",
                    "Dedicated school transit corridor via Gopala Extension, Gandhi Park, and Alkola Circle to PES Campus", 12.00, "school",
                    new Object[][]{
                        {"Gopala Krishna Temple", 13.91800000, 75.56100000, 1},
                        {"Gandhi Park (Nehru Road)", 13.92900000, 75.56800000, 2},
                        {"Mahaveer Circle", 13.93280000, 75.56300000, 3},
                        {"Alkola Circle (Sagar Road)", 13.94740000, 75.54330000, 4},
                        {"PES Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000, 5}
                    }
                );

                insertRouteAndStopsWithCategory(
                    201, "PU Route 1: Vinobhanagar 100ft Road to PES Campus", "Vinobhanagar 100ft Road", "PES Campus, Sagar Road",
                    "Dedicated PU College transit route connecting Vinobhanagar residential areas and APMC to PES Campus", 11.50, "pu",
                    new Object[][]{
                        {"Vinobhanagar 100ft Road", 13.94920000, 75.55920000, 1},
                        {"Shivamogga KSRTC Stand", 13.92899000, 75.56806000, 2},
                        {"Navule Bypass Junction", 13.95110000, 75.53500000, 3},
                        {"Kotegangoor Post", 13.95750000, 75.51950000, 4},
                        {"PES Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000, 5}
                    }
                );
            }

            // 10. Seed School & PU Students and Parents if not present
            Integer schStudentCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE username IN ('aarav', 'ananya')", Integer.class);
            if (schStudentCount == null || schStudentCount == 0) {
                System.out.println("[Seeder] Populating default School & PU Students & Parents...");
                String studentHash = passwordService.hashPassword("student123");
                String parentHash = passwordService.hashPassword("parent123");

                // Seed School Student (Aarav)
                insertSchoolPuStudent("aarav", "aarav@pesvidyamandir.edu", studentHash, "Aarav Sharma", "SCH-2026-05A", "PES Vidya Mandir", "9845112233", "school", "5th Standard", "A");
                Integer aaravStudentId = jdbcTemplate.queryForObject("SELECT id FROM students WHERE roll_number = 'SCH-2026-05A'", Integer.class);

                // Seed PU Student (Ananya)
                insertSchoolPuStudent("ananya", "ananya@pespucollege.edu", studentHash, "Ananya Rao", "PU-2026-11S", "PES PU College", "9845998877", "pu", "1st PUC (PCMB)", "B");
                Integer ananyaStudentId = jdbcTemplate.queryForObject("SELECT id FROM students WHERE roll_number = 'PU-2026-11S'", Integer.class);

                // Seed School Parent (Sunil Sharma)
                insertParent("schoolparent", "sunil.sharma@gmail.com", parentHash, "Sunil Sharma", "9845112233", "Gopala Extension, Shivamogga");
                Integer schoolParentId = jdbcTemplate.queryForObject("SELECT id FROM parents WHERE phone = '9845112233'", Integer.class);

                // Map School Parent to Aarav
                Integer gopalaStopId = jdbcTemplate.queryForObject("SELECT id FROM bus_stops WHERE route_id = 101 AND stop_order = 1", Integer.class);
                Integer pesStopId101 = jdbcTemplate.queryForObject("SELECT id FROM bus_stops WHERE route_id = 101 AND stop_order = 5", Integer.class);
                jdbcTemplate.update("""
                    INSERT INTO parent_student_map (parent_id, student_id, relationship, assigned_bus_id, assigned_route_id, pickup_stop_id, drop_stop_id, pickup_time, drop_time)
                    VALUES (?, ?, 'Father', 101, 101, ?, ?, '07:45 AM', '03:45 PM')
                """, schoolParentId, aaravStudentId, gopalaStopId, pesStopId101);

                // Seed PU Parent (Radhika Rao)
                insertParent("puparent", "radhika.rao@gmail.com", parentHash, "Radhika Rao", "9845998877", "Vinobhanagar, Shivamogga");
                Integer puParentId = jdbcTemplate.queryForObject("SELECT id FROM parents WHERE phone = '9845998877'", Integer.class);

                // Map PU Parent to Ananya
                Integer vinobhaStopId = jdbcTemplate.queryForObject("SELECT id FROM bus_stops WHERE route_id = 201 AND stop_order = 1", Integer.class);
                Integer pesStopId201 = jdbcTemplate.queryForObject("SELECT id FROM bus_stops WHERE route_id = 201 AND stop_order = 5", Integer.class);
                jdbcTemplate.update("""
                    INSERT INTO parent_student_map (parent_id, student_id, relationship, assigned_bus_id, assigned_route_id, pickup_stop_id, drop_stop_id, pickup_time, drop_time)
                    VALUES (?, ?, 'Mother', 102, 201, ?, ?, '08:00 AM', '04:30 PM')
                """, puParentId, ananyaStudentId, vinobhaStopId, pesStopId201);
            }

            // 11. Ensure Route Management Schema Extensions & View (MySQL-safe column checks)
            try {
                ensureColumnExists("routes", "starting_point", "VARCHAR(100) DEFAULT NULL");
                ensureColumnExists("routes", "departure_time", "VARCHAR(20) DEFAULT '08:00 AM'");
                ensureColumnExists("routes", "estimated_arrival_time", "VARCHAR(20) DEFAULT '09:00 AM'");
                ensureColumnExists("routes", "status", "ENUM('active', 'inactive') DEFAULT 'active'");
                ensureColumnExists("routes", "assigned_bus_id", "INT DEFAULT NULL");
                ensureColumnExists("routes", "assigned_driver_id", "INT DEFAULT NULL");
                jdbcTemplate.execute("UPDATE routes SET starting_point = source WHERE starting_point IS NULL OR starting_point = ''");

                ensureColumnExists("buses", "assigned_route_id", "INT DEFAULT NULL");
                ensureColumnExists("drivers", "assigned_bus_id", "INT DEFAULT NULL");
                ensureColumnExists("drivers", "assigned_route_id", "INT DEFAULT NULL");
                ensureColumnExists("bus_locations", "accuracy", "DECIMAL(8,2) DEFAULT NULL");
                ensureColumnExists("trips", "broadcaster_session_id", "VARCHAR(128) DEFAULT NULL");

                jdbcTemplate.execute("""
                    CREATE OR REPLACE VIEW route_stops AS
                    SELECT id AS stop_id, id, route_id, stop_name, stop_order, latitude, longitude, created_at
                    FROM bus_stops
                """);
            } catch (Exception e) {
                System.out.println("[Seeder] Note on route extensions: " + e.getMessage());
            }

            // 12. Ensure Route 10 (Bhadravathi Old Town) and Bus 10 + clean route assignments exist
            try {
                Integer hasBus10 = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM buses WHERE id = 10 OR bus_number = 'KA-14-PES-110'", Integer.class);
                if (hasBus10 == null || hasBus10 == 0) {
                    jdbcTemplate.update("INSERT INTO buses (id, bus_number, bus_name, capacity, status, category, assigned_route_id) VALUES (10, 'KA-14-PES-110', 'PESITM Old Town Express 10', 55, 'active', 'college', 10)");
                }
                Integer hasRoute10 = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM routes WHERE id = 10", Integer.class);
                if (hasRoute10 == null || hasRoute10 == 0) {
                    jdbcTemplate.update("""
                        INSERT INTO routes (id, route_name, source, starting_point, destination, departure_time, estimated_arrival_time, status, assigned_bus_id, assigned_driver_id, description, total_distance_km, category)
                        VALUES (10, 'Route 10: Old town (Bhadravathi)', 'Siddharudha nagar', 'Siddharudha nagar', 'PESITM Campus, Sagar Road', '06:41 AM', '07:45 AM', 'active', 10, 2,
                                'Bhadravathi Old Town via Siddharudha nagar, Kanchibaglu, Hosmane, Rangappa Circle, Halappa Circle, KSRTC, Kadadakatte, Machenahalli, Nidige, Malavagoppa, Harige to PESITM Campus', 40.70, 'college')
                    """);
                    Object[][] route10Stops = new Object[][]{
                        {"Siddharudha nagar", 13.84420000, 75.70950000, 1},
                        {"Kanchibaglu", 13.84600000, 75.70820000, 2},
                        {"Hosmane last circle", 13.85550000, 75.70100000, 3},
                        {"Hosmane tamil school", 13.85420000, 75.70220000, 4},
                        {"Hosmane bhovi colony(Temple)", 13.85280000, 75.70350000, 5},
                        {"Rangappa Circle", 13.85110000, 75.70470000, 6},
                        {"Madhavchari circle", 13.84750000, 75.70300000, 7},
                        {"Market", 13.84520000, 75.70160000, 8},
                        {"Halappa Circle", 13.84310000, 75.70030000, 9},
                        {"KSRTC bus stand", 13.84358800, 75.70318500, 10},
                        {"Hutta stop", 13.84591200, 75.69350000, 11},
                        {"Vidhyadhiraja (ITI)", 13.84946300, 75.68377700, 12},
                        {"kadada katte", 13.85411300, 75.68154500, 13},
                        {"Bilki cross", 13.85842800, 75.67550000, 14},
                        {"JD katte", 13.86746100, 75.67136900, 15},
                        {"Old JD katte", 13.87244500, 75.66335700, 16},
                        {"Dairy", 13.88107800, 75.65655700, 17},
                        {"Machenhalli (KEONICS)", 13.88572400, 75.64774100, 18},
                        {"Bidre (malnad hsptl)", 13.88749200, 75.64443100, 19},
                        {"Nidge", 13.88723400, 75.63002600, 20},
                        {"Jail road (sogane cross)", 13.89250000, 75.62550000, 21},
                        {"Malavagoppa Bakery", 13.89862600, 75.62203300, 22},
                        {"Malavagoppa temple", 13.90220000, 75.61650000, 23},
                        {"Sugar Factory", 13.90750000, 75.60950000, 24},
                        {"Harige", 13.91117800, 75.60175300, 25},
                        {"PESITM Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000, 26}
                    };
                    for (Object[] st : route10Stops) {
                        jdbcTemplate.update("INSERT INTO bus_stops (route_id, stop_name, latitude, longitude, stop_order) VALUES (10, ?, ?, ?, ?)",
                                st[0], BigDecimal.valueOf((Double) st[1]), BigDecimal.valueOf((Double) st[2]), st[3]);
                    }
                    System.out.println("[Seeder] Added Route 10 (Old town Bhadravathi) with 26 sequential stops.");
                }
            } catch (Exception e) {
                System.out.println("[Seeder] Note on Route 10 seeding: " + e.getMessage());
            }

            // 13. Canonical Stop Catalog (master_stops) to reuse stops and avoid duplicate bus stop records
            try {
                jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS master_stops (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        stop_name VARCHAR(150) NOT NULL,
                        normalized_name VARCHAR(150) NOT NULL UNIQUE,
                        latitude DECIMAL(10, 8) NOT NULL,
                        longitude DECIMAL(11, 8) NOT NULL,
                        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
                """);
                ensureColumnExists("bus_stops", "catalog_stop_id", "INT DEFAULT NULL");

                jdbcTemplate.execute("""
                    INSERT IGNORE INTO master_stops (stop_name, normalized_name, latitude, longitude)
                    SELECT MIN(stop_name), LOWER(TRIM(stop_name)), AVG(latitude), AVG(longitude)
                    FROM bus_stops
                    WHERE stop_name IS NOT NULL AND TRIM(stop_name) <> ''
                    GROUP BY LOWER(TRIM(stop_name))
                """);

                // Ensure all 26 Bhadravathi Route 10 (Old town) stops exist in master_stops for From/Destination search
                Object[][] oldTownMasterStops = new Object[][]{
                    {"Siddharudha nagar", 13.84420000, 75.70950000},
                    {"Kanchibaglu", 13.84600000, 75.70820000},
                    {"Hosmane last circle", 13.85550000, 75.70100000},
                    {"Hosmane tamil school", 13.85420000, 75.70220000},
                    {"Hosmane bhovi colony(Temple)", 13.85280000, 75.70350000},
                    {"Rangappa Circle", 13.85110000, 75.70470000},
                    {"Madhavchari circle", 13.84750000, 75.70300000},
                    {"Market", 13.84520000, 75.70160000},
                    {"Halappa Circle", 13.84310000, 75.70030000},
                    {"KSRTC bus stand", 13.84358800, 75.70318500},
                    {"Hutta stop", 13.84591200, 75.69350000},
                    {"Vidhyadhiraja (ITI)", 13.84946300, 75.68377700},
                    {"kadada katte", 13.85411300, 75.68154500},
                    {"Bilki cross", 13.85842800, 75.67550000},
                    {"JD katte", 13.86746100, 75.67136900},
                    {"Old JD katte", 13.87244500, 75.66335700},
                    {"Dairy", 13.88107800, 75.65655700},
                    {"Machenhalli (KEONICS)", 13.88572400, 75.64774100},
                    {"Bidre (malnad hsptl)", 13.88749200, 75.64443100},
                    {"Nidge", 13.88723400, 75.63002600},
                    {"Jail road (sogane cross)", 13.89250000, 75.62550000},
                    {"Malavagoppa Bakery", 13.89862600, 75.62203300},
                    {"Malavagoppa temple", 13.90220000, 75.61650000},
                    {"Sugar Factory", 13.90750000, 75.60950000},
                    {"Harige", 13.91117800, 75.60175300},
                    {"PESITM Campus Main Gate (Sagar Road)", 13.96150000, 75.50820000}
                };
                for (Object[] st : oldTownMasterStops) {
                    String sName = (String) st[0];
                    jdbcTemplate.update(
                        "INSERT IGNORE INTO master_stops (stop_name, normalized_name, latitude, longitude) VALUES (?, ?, ?, ?)",
                        sName, sName.toLowerCase(), BigDecimal.valueOf((Double) st[1]), BigDecimal.valueOf((Double) st[2])
                    );
                }

                jdbcTemplate.execute("""
                    UPDATE bus_stops bs
                    JOIN master_stops ms ON LOWER(TRIM(bs.stop_name)) = ms.normalized_name
                    SET bs.catalog_stop_id = ms.id
                    WHERE bs.catalog_stop_id IS NULL
                """);
            } catch (Exception e) {
                System.out.println("[Seeder] Note on master_stops catalog: " + e.getMessage());
            }

            // 14. Official College Student Records, Student Registrations & Verification OTPs
            try {
                jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS official_college_students (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        student_id VARCHAR(30) NOT NULL UNIQUE,
                        usn VARCHAR(30) NULL UNIQUE,
                        pending_usn VARCHAR(30) NULL,
                        full_name VARCHAR(120) NOT NULL,
                        department VARCHAR(100) NOT NULL,
                        year_of_study VARCHAR(30) NOT NULL,
                        email VARCHAR(120) NOT NULL UNIQUE,
                        phone VARCHAR(20) NOT NULL,
                        pickup_stop VARCHAR(150) NULL,
                        usn_verification_status ENUM('Verified', 'USN Pending') NOT NULL DEFAULT 'Verified',
                        registration_completed BOOLEAN NOT NULL DEFAULT FALSE,
                        admin_verification_code VARCHAR(12) NULL,
                        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                        INDEX idx_official_student_name (full_name),
                        INDEX idx_official_student_status (registration_completed, usn_verification_status)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
                """);

                jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS student_registrations (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        official_student_id INT NOT NULL UNIQUE,
                        user_id INT NOT NULL UNIQUE,
                        student_profile_id INT NULL UNIQUE,
                        registered_identifier VARCHAR(30) NOT NULL,
                        student_id_code VARCHAR(30) NOT NULL,
                        usn VARCHAR(30) NULL,
                        pending_usn VARCHAR(30) NULL,
                        full_name VARCHAR(120) NOT NULL,
                        department VARCHAR(100) NOT NULL,
                        year_of_study VARCHAR(30) NOT NULL,
                        email VARCHAR(120) NOT NULL,
                        phone VARCHAR(20) NOT NULL,
                        pickup_stop VARCHAR(150) NULL,
                        usn_verification_status ENUM('Verified', 'USN Pending') NOT NULL DEFAULT 'Verified',
                        registered_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        usn_submitted_at TIMESTAMP NULL,
                        CONSTRAINT fk_reg_official_student FOREIGN KEY (official_student_id)
                            REFERENCES official_college_students(id) ON DELETE CASCADE,
                        CONSTRAINT fk_reg_user FOREIGN KEY (user_id)
                            REFERENCES users(id) ON DELETE CASCADE,
                        CONSTRAINT fk_reg_student_profile FOREIGN KEY (student_profile_id)
                            REFERENCES students(id) ON DELETE SET NULL
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
                """);

                jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS student_verification_otps (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        official_student_id INT NOT NULL,
                        otp_hash VARCHAR(255) NOT NULL,
                        expires_at TIMESTAMP NOT NULL,
                        used BOOLEAN NOT NULL DEFAULT FALSE,
                        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        CONSTRAINT fk_otp_official_student FOREIGN KEY (official_student_id)
                            REFERENCES official_college_students(id) ON DELETE CASCADE,
                        INDEX idx_otp_official (official_student_id, used, expires_at)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
                """);

                jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS student_fee_payments (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        user_id INT NULL,
                        student_name VARCHAR(120) NOT NULL,
                        student_email VARCHAR(120) NULL,
                        usn VARCHAR(40) NOT NULL,
                        department VARCHAR(50) NOT NULL,
                        study_year VARCHAR(30) NOT NULL,
                        section VARCHAR(20) NOT NULL,
                        semester VARCHAR(20) NOT NULL,
                        contact_phone VARCHAR(20) NULL,
                        utr_number VARCHAR(80) NULL,
                        recipient_email VARCHAR(120) NOT NULL,
                        recipient_contact_person VARCHAR(100) NOT NULL,
                        email_subject VARCHAR(255) NOT NULL,
                        receipt_filename VARCHAR(255) NOT NULL,
                        receipt_original_name VARCHAR(255) NULL,
                        email_delivery_status VARCHAR(50) NOT NULL DEFAULT 'LOGGED_FOR_DEPARTMENT',
                        submitted_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        CONSTRAINT fk_fee_user FOREIGN KEY (user_id)
                            REFERENCES users(id) ON DELETE SET NULL,
                        INDEX idx_fee_usn (usn),
                        INDEX idx_fee_dept (department, recipient_email)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
                """);
                try {
                    jdbcTemplate.execute("ALTER TABLE student_fee_payments ADD COLUMN student_email VARCHAR(120) NULL AFTER student_name");
                } catch (Exception ignored) {
                    // Column already exists
                }

                // Idempotently link pre-seeded college demo students (student1 / student2) if not yet in official_college_students
                Integer officialCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM official_college_students", Integer.class);
                if (officialCount == null || officialCount == 0) {
                    jdbcTemplate.execute("""
                        INSERT IGNORE INTO official_college_students
                            (student_id, usn, full_name, department, year_of_study, email, phone, pickup_stop, usn_verification_status, registration_completed, admin_verification_code)
                        SELECT
                            CONCAT('PESITM-STU-', LPAD(s.id, 4, '0')),
                            UPPER(TRIM(s.roll_number)),
                            u.full_name,
                            COALESCE(NULLIF(TRIM(s.department), ''), 'Computer Science'),
                            '3rd Year',
                            u.email,
                            COALESCE(NULLIF(TRIM(s.phone), ''), '9000000000'),
                            'Shivamogga KSRTC Central Stand',
                            'Verified',
                            TRUE,
                            '482910'
                        FROM students s
                        JOIN users u ON s.user_id = u.id
                        WHERE (s.category IS NULL OR s.category = 'college')
                          AND u.role = 'student'
                    """);

                    jdbcTemplate.execute("""
                        INSERT IGNORE INTO student_registrations
                            (official_student_id, user_id, student_profile_id, registered_identifier, student_id_code, usn, full_name, department, year_of_study, email, phone, pickup_stop, usn_verification_status)
                        SELECT
                            o.id,
                            u.id,
                            s.id,
                            o.usn,
                            o.student_id,
                            o.usn,
                            o.full_name,
                            o.department,
                            o.year_of_study,
                            o.email,
                            o.phone,
                            o.pickup_stop,
                            'Verified'
                        FROM official_college_students o
                        JOIN users u ON LOWER(u.email) = LOWER(o.email)
                        JOIN students s ON s.user_id = u.id
                        WHERE o.registration_completed = TRUE
                    """);
                }
            } catch (Exception e) {
                System.out.println("[Seeder] Note on official college students schema: " + e.getMessage());
            }

            // 15. Secure Admin & Super Admin Authorization table + exclusive Super Admin seed
            try {
                jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS admins (
                        admin_id INT AUTO_INCREMENT PRIMARY KEY,
                        user_id INT NULL UNIQUE,
                        name VARCHAR(120) NOT NULL,
                        email VARCHAR(120) NOT NULL UNIQUE,
                        phone VARCHAR(20) NOT NULL,
                        department VARCHAR(100) NOT NULL,
                        password_hash VARCHAR(255) NOT NULL,
                        role ENUM('ADMIN', 'SUPER_ADMIN') NOT NULL DEFAULT 'ADMIN',
                        approval_status ENUM('PENDING', 'APPROVED', 'REJECTED') NOT NULL DEFAULT 'PENDING',
                        created_date TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        approved_by INT NULL,
                        approved_date TIMESTAMP NULL,
                        active_status BOOLEAN NOT NULL DEFAULT FALSE,
                        CONSTRAINT fk_admin_user FOREIGN KEY (user_id)
                            REFERENCES users(id) ON DELETE SET NULL,
                        CONSTRAINT fk_admin_approved_by FOREIGN KEY (approved_by)
                            REFERENCES admins(admin_id) ON DELETE SET NULL,
                        INDEX idx_admin_status (role, approval_status, active_status)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
                """);

                // Seed exclusive Super Admin account (only 1 allowed)
                Integer superAdminCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM admins WHERE role = 'SUPER_ADMIN'", Integer.class);
                if (superAdminCount == null || superAdminCount == 0) {
                    String superHash = passwordService.hashPassword("SuperAdmin@123");
                    Integer superUserId = null;
                    try {
                        superUserId = jdbcTemplate.queryForObject(
                                "SELECT id FROM users WHERE LOWER(email) = 'superadmin@pesitm.edu' OR LOWER(username) = 'superadmin' LIMIT 1",
                                Integer.class);
                    } catch (Exception ignored) {}

                    if (superUserId == null) {
                        jdbcTemplate.update(
                            "INSERT INTO users (username, email, password_hash, full_name, role, is_active) VALUES (?, ?, ?, ?, 'super_admin', TRUE)",
                            "superadmin", "superadmin@pesitm.edu", superHash, "PESITM Super Admin"
                        );
                        superUserId = jdbcTemplate.queryForObject(
                                "SELECT id FROM users WHERE LOWER(email) = 'superadmin@pesitm.edu' LIMIT 1",
                                Integer.class);
                    } else {
                        jdbcTemplate.update(
                            "UPDATE users SET role = 'super_admin', is_active = TRUE WHERE id = ?",
                            superUserId
                        );
                    }

                    jdbcTemplate.update("""
                        INSERT IGNORE INTO admins
                            (user_id, name, email, phone, department, password_hash, role, approval_status, approved_date, active_status)
                        VALUES (?, 'PESITM Super Admin', 'superadmin@pesitm.edu', '9900000001', 'Central Administration', ?, 'SUPER_ADMIN', 'APPROVED', NOW(), TRUE)
                    """, superUserId, superHash);
                }

                // Backfill existing pre-seeded 'admin' users into admins table as APPROVED ADMIN so existing admin login keeps working
                Integer superAdminId = null;
                try {
                    superAdminId = jdbcTemplate.queryForObject(
                            "SELECT admin_id FROM admins WHERE role = 'SUPER_ADMIN' ORDER BY admin_id ASC LIMIT 1",
                            Integer.class);
                } catch (Exception ignored) {}

                jdbcTemplate.update("""
                    INSERT IGNORE INTO admins
                        (user_id, name, email, phone, department, password_hash, role, approval_status, approved_by, approved_date, active_status)
                    SELECT
                        u.id,
                        u.full_name,
                        u.email,
                        '9000000000',
                        'Transport & Administration',
                        u.password_hash,
                        'ADMIN',
                        'APPROVED',
                        ?,
                        NOW(),
                        u.is_active
                    FROM users u
                    LEFT JOIN admins a ON a.user_id = u.id
                    WHERE LOWER(u.role) = 'admin' AND a.admin_id IS NULL
                """, superAdminId);
            } catch (Exception e) {
                System.out.println("[Seeder] Note on admins authorization schema: " + e.getMessage());
            }

            // 16. Dynamic Bus Tracking & Automatic Rerouting minimal schema updates
            try {
                ensureColumnExists("routes", "original_route_geometry", "MEDIUMTEXT NULL");
                ensureColumnExists("routes", "start_latitude", "DECIMAL(10,7) NULL");
                ensureColumnExists("routes", "start_longitude", "DECIMAL(10,7) NULL");
                ensureColumnExists("routes", "destination_latitude", "DECIMAL(10,7) NULL");
                ensureColumnExists("routes", "destination_longitude", "DECIMAL(10,7) NULL");
                ensureColumnExists("trips", "active_route_geometry", "MEDIUMTEXT NULL");
                ensureColumnExists("bus_locations", "accuracy", "DECIMAL(8,2) NULL");
                ensureColumnExists("bus_locations", "fix_timestamp_ms", "BIGINT NULL");
                ensureColumnExists("trips", "route_version", "INT NOT NULL DEFAULT 1");
                ensureColumnExists("trips", "route_deviation_status", "VARCHAR(30) NOT NULL DEFAULT 'ON_ROUTE'");
                ensureColumnExists("trips", "consecutive_off_route", "INT NOT NULL DEFAULT 0");
                ensureColumnExists("trips", "consecutive_on_route", "INT NOT NULL DEFAULT 0");
                ensureColumnExists("trips", "next_required_stop_id", "INT NULL");
                ensureColumnExists("trips", "last_gps_update", "TIMESTAMP NULL");
                ensureColumnExists("trips", "rerouted_at", "TIMESTAMP NULL");
                ensureColumnExists("trips", "reroute_reason", "VARCHAR(255) NULL");

                jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS trip_route_changes (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        trip_id INT NOT NULL,
                        route_version INT NOT NULL DEFAULT 1,
                        event_type VARCHAR(40) NOT NULL,
                        reason VARCHAR(255) NULL,
                        bus_lat DECIMAL(10, 8) NULL,
                        bus_lon DECIMAL(11, 8) NULL,
                        next_stop_id INT NULL,
                        road_distance_km DECIMAL(8, 2) NULL,
                        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        CONSTRAINT fk_rc_trip FOREIGN KEY (trip_id)
                            REFERENCES trips(id) ON DELETE CASCADE,
                        INDEX idx_rc_trip_time (trip_id, created_at)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
                """);
            } catch (Exception e) {
                System.out.println("[Seeder] Note on dynamic rerouting schema: " + e.getMessage());
            }

            // 17. Ensure default School & PU routes (101, 201) are linked to School & PU buses and drivers when unassigned
            try {
                Integer schoolDriverId = null;
                Integer puDriverId = null;
                try {
                    schoolDriverId = jdbcTemplate.queryForObject(
                            "SELECT d.id FROM drivers d JOIN users u ON d.user_id = u.id WHERE u.username = 'schooldriver' LIMIT 1",
                            Integer.class);
                } catch (Exception ignored) {}
                try {
                    puDriverId = jdbcTemplate.queryForObject(
                            "SELECT d.id FROM drivers d JOIN users u ON d.user_id = u.id WHERE u.username = 'pudriver' LIMIT 1",
                            Integer.class);
                } catch (Exception ignored) {}

                if (schoolDriverId != null) {
                    int updated101 = jdbcTemplate.update("""
                        UPDATE routes
                        SET assigned_bus_id = 101,
                            assigned_driver_id = ?,
                            departure_time = COALESCE(NULLIF(departure_time, ''), '07:45 AM'),
                            estimated_arrival_time = COALESCE(NULLIF(estimated_arrival_time, ''), '08:30 AM')
                        WHERE id = 101 AND assigned_bus_id IS NULL AND assigned_driver_id IS NULL
                    """, schoolDriverId);
                    if (updated101 > 0) {
                        jdbcTemplate.update("UPDATE buses SET assigned_route_id = 101 WHERE id = 101 AND assigned_route_id IS NULL");
                        jdbcTemplate.update("UPDATE drivers SET assigned_bus_id = 101, assigned_route_id = 101 WHERE id = ?", schoolDriverId);
                    }
                }

                if (puDriverId != null) {
                    int updated201 = jdbcTemplate.update("""
                        UPDATE routes
                        SET assigned_bus_id = 102,
                            assigned_driver_id = ?,
                            departure_time = COALESCE(NULLIF(departure_time, ''), '08:00 AM'),
                            estimated_arrival_time = COALESCE(NULLIF(estimated_arrival_time, ''), '08:45 AM')
                        WHERE id = 201 AND assigned_bus_id IS NULL AND assigned_driver_id IS NULL
                    """, puDriverId);
                    if (updated201 > 0) {
                        jdbcTemplate.update("UPDATE buses SET assigned_route_id = 201 WHERE id = 102 AND assigned_route_id IS NULL");
                        jdbcTemplate.update("UPDATE drivers SET assigned_bus_id = 102, assigned_route_id = 201 WHERE id = ?", puDriverId);
                    }
                }
            } catch (Exception e) {
                System.out.println("[Seeder] Note on School/PU driver route assignment: " + e.getMessage());
            }

            // 19. School & PU Admin Module Safe Schema Upgrades (non-destructive)
            upgradeSchoolPuSchemaSafely();

            System.out.println("[Seeder] School & PU Bus module schema and initial data ready!");
        } catch (Exception e) {
            System.err.println("[Seeder School/PU Notice]: " + e.getMessage());
        }
    }

    private void upgradeSchoolPuSchemaSafely() {
        try {
            // Driver category & expanded statuses (preserving college & existing enum values)
            ensureColumnExists("drivers", "category", "ENUM('college', 'school', 'pu') NOT NULL DEFAULT 'college'");
            jdbcTemplate.update("UPDATE drivers d JOIN users u ON d.user_id = u.id SET d.category = 'school' WHERE u.username = 'schooldriver' AND d.category = 'college'");
            jdbcTemplate.update("UPDATE drivers d JOIN users u ON d.user_id = u.id SET d.category = 'pu' WHERE u.username = 'pudriver' AND d.category = 'college'");
            jdbcTemplate.update("UPDATE drivers d JOIN routes r ON (d.assigned_route_id = r.id OR r.assigned_driver_id = d.id) SET d.category = r.category WHERE r.category IN ('school', 'pu') AND d.category = 'college'");
            jdbcTemplate.update("UPDATE drivers d JOIN buses b ON d.assigned_bus_id = b.id SET d.category = b.category WHERE b.category IN ('school', 'pu') AND d.category = 'college'");

            try {
                jdbcTemplate.execute("ALTER TABLE drivers MODIFY COLUMN status ENUM('available', 'on_trip', 'inactive', 'on_leave') DEFAULT 'available'");
            } catch (Exception ex) {
                System.out.println("[Migration] drivers.status note: " + ex.getMessage());
            }
            try {
                jdbcTemplate.execute("ALTER TABLE buses MODIFY COLUMN status ENUM('active', 'inactive', 'maintenance', 'available', 'on_trip', 'in_repair', 'out_of_service') DEFAULT 'active'");
            } catch (Exception ex) {
                System.out.println("[Migration] buses.status note: " + ex.getMessage());
            }
            try {
                jdbcTemplate.execute("ALTER TABLE trips MODIFY COLUMN status ENUM('active', 'completed', 'cancelled', 'replaced') DEFAULT 'active'");
            } catch (Exception ex) {
                System.out.println("[Migration] trips.status note: " + ex.getMessage());
            }

            // Direct bus/route/stop/time assignment columns on students + backfill from parent_student_map
            ensureColumnExists("students", "assigned_bus_id", "INT DEFAULT NULL");
            ensureColumnExists("students", "assigned_route_id", "INT DEFAULT NULL");
            ensureColumnExists("students", "pickup_stop_id", "INT DEFAULT NULL");
            ensureColumnExists("students", "drop_stop_id", "INT DEFAULT NULL");
            ensureColumnExists("students", "pickup_time", "VARCHAR(20) DEFAULT NULL");
            ensureColumnExists("students", "drop_time", "VARCHAR(20) DEFAULT NULL");
            jdbcTemplate.update("""
                UPDATE students s
                JOIN (
                    SELECT student_id,
                           MAX(assigned_bus_id) AS assigned_bus_id,
                           MAX(assigned_route_id) AS assigned_route_id,
                           MAX(pickup_stop_id) AS pickup_stop_id,
                           MAX(drop_stop_id) AS drop_stop_id,
                           MAX(pickup_time) AS pickup_time,
                           MAX(drop_time) AS drop_time
                    FROM parent_student_map
                    GROUP BY student_id
                ) m ON s.id = m.student_id
                SET s.assigned_bus_id = COALESCE(s.assigned_bus_id, m.assigned_bus_id),
                    s.assigned_route_id = COALESCE(s.assigned_route_id, m.assigned_route_id),
                    s.pickup_stop_id = COALESCE(s.pickup_stop_id, m.pickup_stop_id),
                    s.drop_stop_id = COALESCE(s.drop_stop_id, m.drop_stop_id),
                    s.pickup_time = COALESCE(s.pickup_time, m.pickup_time),
                    s.drop_time = COALESCE(s.drop_time, m.drop_time)
                WHERE s.assigned_route_id IS NULL OR s.assigned_bus_id IS NULL
            """);

            // Optional schedule time on bus_stops & endpoints on routes
            ensureColumnExists("bus_stops", "scheduled_time", "VARCHAR(20) DEFAULT NULL");
            ensureColumnExists("routes", "start_latitude", "DECIMAL(10, 8) DEFAULT NULL");
            ensureColumnExists("routes", "start_longitude", "DECIMAL(11, 8) DEFAULT NULL");
            ensureColumnExists("routes", "destination_latitude", "DECIMAL(10, 8) DEFAULT NULL");
            ensureColumnExists("routes", "destination_longitude", "DECIMAL(11, 8) DEFAULT NULL");
            ensureColumnExists("trips", "last_gps_update", "TIMESTAMP NULL");
            ensureColumnExists("trips", "next_required_stop_id", "INT DEFAULT NULL");

            // Assignment & Replacement Audit + Temporary Schedule History
            jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS route_assignments_history (
                    id INT AUTO_INCREMENT PRIMARY KEY,
                    route_id INT NOT NULL,
                    category VARCHAR(20) DEFAULT 'school',
                    action_type VARCHAR(30) NOT NULL,
                    assignment_mode VARCHAR(20) NOT NULL DEFAULT 'permanent',
                    previous_bus_id INT NULL,
                    new_bus_id INT NULL,
                    previous_driver_id INT NULL,
                    new_driver_id INT NULL,
                    original_bus_id INT NULL,
                    original_driver_id INT NULL,
                    reason VARCHAR(150) NULL,
                    notes TEXT NULL,
                    effective_from DATE NULL,
                    effective_to DATE NULL,
                    active_temporary BOOLEAN DEFAULT FALSE,
                    trip_id INT NULL,
                    changed_by_user_id INT NULL,
                    changed_by_name VARCHAR(100) NULL,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    INDEX idx_rah_route (route_id, created_at),
                    INDEX idx_rah_temp (active_temporary, effective_to),
                    CONSTRAINT fk_rah_route FOREIGN KEY (route_id) REFERENCES routes(id) ON DELETE CASCADE
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """);
        } catch (Exception e) {
            System.out.println("[Migration] School & PU safe schema upgrade note: " + e.getMessage());
        }
    }

    private void ensureColumnExists(String tableName, String columnName, String columnDefinition) {
        Integer exists = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?",
            Integer.class, tableName, columnName
        );
        if (exists == null || exists == 0) {
            jdbcTemplate.execute("ALTER TABLE " + tableName + " ADD COLUMN " + columnName + " " + columnDefinition);
        }
    }

    private void insertRouteAndStopsWithCategory(int routeId, String name, String src, String dest, String desc, double dist, String category, Object[][] stops) {
        jdbcTemplate.update("INSERT INTO routes (id, route_name, source, destination, description, total_distance_km, category) VALUES (?, ?, ?, ?, ?, ?, ?)",
                routeId, name, src, dest, desc, BigDecimal.valueOf(dist), category);

        for (Object[] stop : stops) {
            jdbcTemplate.update("INSERT INTO bus_stops (route_id, stop_name, latitude, longitude, stop_order) VALUES (?, ?, ?, ?, ?)",
                    routeId, stop[0], BigDecimal.valueOf((Double) stop[1]), BigDecimal.valueOf((Double) stop[2]), stop[3]);
        }
    }

    private void insertSchoolPuStudent(String username, String email, String passwordHash, String fullName,
                                       String rollNo, String dept, String phone, String category, String grade, String sec) {
        jdbcTemplate.update("INSERT INTO users (username, email, password_hash, full_name, role) VALUES (?, ?, ?, ?, 'student')", username, email, passwordHash, fullName);
        Integer userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Integer.class, username);
        jdbcTemplate.update("INSERT INTO students (user_id, roll_number, department, phone, category, grade_or_class, section) VALUES (?, ?, ?, ?, ?, ?, ?)",
                userId, rollNo, dept, phone, category, grade, sec);
    }

    private void insertParent(String username, String email, String passwordHash, String fullName, String phone, String address) {
        jdbcTemplate.update("INSERT INTO users (username, email, password_hash, full_name, role) VALUES (?, ?, ?, ?, 'parent')", username, email, passwordHash, fullName);
        Integer userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = ?", Integer.class, username);
        jdbcTemplate.update("INSERT INTO parents (user_id, phone, address) VALUES (?, ?, ?)", userId, phone, address);
    }
}

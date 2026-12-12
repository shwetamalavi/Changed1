-- ====================================================================
-- College Bus Tracking System: "Where is my PESIT Bus?"
-- Database Schema for MySQL 8.0
-- ====================================================================

-- 1. Create Database if not exists
CREATE DATABASE IF NOT EXISTS college_bus_tracker
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE college_bus_tracker;

-- 2. Drop existing tables in reverse dependency order if recreating
DROP TABLE IF EXISTS bus_locations;
DROP TABLE IF EXISTS trips;
DROP TABLE IF EXISTS bus_stops;
DROP TABLE IF EXISTS routes;
DROP TABLE IF EXISTS buses;
DROP TABLE IF EXISTS drivers;
DROP TABLE IF EXISTS students;
DROP TABLE IF EXISTS users;

-- ====================================================================
-- Table 1: users
-- Central user entity for authentication across all three roles.
-- ====================================================================
CREATE TABLE users (
    id INT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    email VARCHAR(100) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(100) NOT NULL,
    role ENUM('student', 'driver', 'admin') NOT NULL,
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ====================================================================
-- Table 2: students
-- Profile information for college students linked to users table.
-- ====================================================================
CREATE TABLE students (
    id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    roll_number VARCHAR(30) NOT NULL UNIQUE,
    department VARCHAR(50) DEFAULT 'Computer Science',
    phone VARCHAR(20) NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_student_user FOREIGN KEY (user_id)
        REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ====================================================================
-- Table 3: drivers
-- Profile information for bus drivers linked to users table.
-- Note: Drivers are NOT permanently bound to buses.
-- ====================================================================
CREATE TABLE drivers (
    id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL UNIQUE,
    license_number VARCHAR(50) NOT NULL UNIQUE,
    phone VARCHAR(20) NOT NULL,
    experience_years INT DEFAULT 0,
    status ENUM('available', 'on_trip', 'inactive') DEFAULT 'available',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_driver_user FOREIGN KEY (user_id)
        REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ====================================================================
-- Table 4: buses
-- College bus fleet records.
-- ====================================================================
CREATE TABLE buses (
    id INT AUTO_INCREMENT PRIMARY KEY,
    bus_number VARCHAR(30) NOT NULL UNIQUE,  -- e.g., 'KA-05-PES-101'
    bus_name VARCHAR(100) NOT NULL,          -- e.g., 'PESIT Express 01'
    capacity INT NOT NULL DEFAULT 50,
    status ENUM('active', 'inactive', 'maintenance') DEFAULT 'active',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ====================================================================
-- Table 5: routes
-- Defined routes between college and various parts of the city.
-- ====================================================================
CREATE TABLE routes (
    id INT AUTO_INCREMENT PRIMARY KEY,
    route_name VARCHAR(100) NOT NULL,        -- e.g., 'Route 1: Majestic to PESIT RR Campus'
    source VARCHAR(100) NOT NULL,
    destination VARCHAR(100) NOT NULL,
    description TEXT NULL,
    total_distance_km DECIMAL(6, 2) DEFAULT 0.00,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ====================================================================
-- Table 6: bus_stops
-- Predefined stops along each route with geographic coordinates.
-- Ordered sequentially by stop_order.
-- ====================================================================
CREATE TABLE bus_stops (
    id INT AUTO_INCREMENT PRIMARY KEY,
    route_id INT NOT NULL,
    stop_name VARCHAR(100) NOT NULL,
    latitude DECIMAL(10, 8) NOT NULL,
    longitude DECIMAL(11, 8) NOT NULL,
    stop_order INT NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_stop_route FOREIGN KEY (route_id)
        REFERENCES routes(id) ON DELETE CASCADE,
    UNIQUE KEY uk_route_stop_order (route_id, stop_order)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ====================================================================
-- Table 7: trips
-- Represents an active or completed trip.
-- Dynamic binding: Driver selects bus and route on trip start.
-- ====================================================================
CREATE TABLE trips (
    id INT AUTO_INCREMENT PRIMARY KEY,
    bus_id INT NOT NULL,
    driver_id INT NOT NULL,
    route_id INT NOT NULL,
    start_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    end_time TIMESTAMP NULL,
    status ENUM('active', 'completed', 'cancelled') DEFAULT 'active',
    notes VARCHAR(255) NULL,
    CONSTRAINT fk_trip_bus FOREIGN KEY (bus_id)
        REFERENCES buses(id) ON DELETE RESTRICT,
    CONSTRAINT fk_trip_driver FOREIGN KEY (driver_id)
        REFERENCES drivers(id) ON DELETE RESTRICT,
    CONSTRAINT fk_trip_route FOREIGN KEY (route_id)
        REFERENCES routes(id) ON DELETE RESTRICT,
    INDEX idx_trip_bus_status (bus_id, status),
    INDEX idx_trip_driver_status (driver_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ====================================================================
-- Table 8: bus_locations
-- Real-time and historical GPS telemetry points received from drivers.
-- ====================================================================
CREATE TABLE bus_locations (
    id INT AUTO_INCREMENT PRIMARY KEY,
    trip_id INT NOT NULL,
    bus_id INT NOT NULL,
    latitude DECIMAL(10, 8) NOT NULL,
    longitude DECIMAL(11, 8) NOT NULL,
    speed DECIMAL(5, 2) DEFAULT 0.00,        -- Speed in km/h
    heading DECIMAL(5, 2) DEFAULT 0.00,      -- Heading in degrees
    timestamp TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_loc_trip FOREIGN KEY (trip_id)
        REFERENCES trips(id) ON DELETE CASCADE,
    CONSTRAINT fk_loc_bus FOREIGN KEY (bus_id)
        REFERENCES buses(id) ON DELETE CASCADE,
    INDEX idx_bus_loc_time (bus_id, timestamp),
    INDEX idx_trip_loc_time (trip_id, timestamp)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;


-- ====================================================================
-- Initial Seed Data: PESITM Shivamogga
-- ====================================================================
INSERT INTO buses (id, bus_number, bus_name, capacity, status) VALUES
(1, 'KA-14-PES-101', 'PESITM Sagar Road Express 01', 55, 'active'),
(2, 'KA-14-PES-102', 'PESITM Vinobhanagar Shuttle 02', 50, 'active'),
(3, 'KA-14-PES-103', 'PESITM Station Line 03', 45, 'active'),
(4, 'KA-14-PES-104', 'PESITM Vidyanagar Line 04', 50, 'inactive')
ON DUPLICATE KEY UPDATE bus_number = VALUES(bus_number), bus_name = VALUES(bus_name);

INSERT INTO routes (id, route_name, source, destination, description, total_distance_km) VALUES
(1, 'Route 1: Shivamogga KSRTC to PESITM Campus', 'Shivamogga KSRTC Central Stand', 'PESITM Campus, Sagar Road', 'Major transit route through central Shivamogga via Gopi Circle, Durgigudi, Alkola, and Navule to PESITM', 11.50),
(2, 'Route 2: Railway Station to PESITM Campus', 'Shivamogga Town Railway Station (SMET)', 'PESITM Campus, Sagar Road', 'Direct connectivity from Shivamogga Town Railway Station via Vinobhanagar and APMC Yard', 12.20),
(3, 'Route 3: Vidyanagar to PESITM Campus', 'Vidyanagar B.H. Road', 'PESITM Campus, Sagar Road', 'Southern Shivamogga residential corridor via Vidyanagar and Savalanga Road junction to PESITM', 13.80)
ON DUPLICATE KEY UPDATE route_name = VALUES(route_name), source = VALUES(source), destination = VALUES(destination);

INSERT INTO bus_stops (route_id, stop_name, latitude, longitude, stop_order) VALUES
(1, 'Shivamogga KSRTC Central Stand', 13.92899000, 75.56806000, 1),
(1, 'Gopi Circle (Nehru Road)', 13.93500000, 75.57150000, 2),
(1, 'Mahaveer Circle (Durgigudi)', 13.93280000, 75.56300000, 3),
(1, 'Alkola Circle (Sagar Road)', 13.94740000, 75.54330000, 4),
(1, 'Navule Bypass / Ring Road Junction', 13.95110000, 75.53500000, 5),
(1, 'Kotegangoor Post', 13.95750000, 75.51950000, 6),
(1, 'PESITM Campus Main Gate (Sagar Road)', 13.96150000, 75.50820000, 7)
ON DUPLICATE KEY UPDATE stop_name = VALUES(stop_name), latitude = VALUES(latitude), longitude = VALUES(longitude);

-- ====================================================================
-- Table 9: official_college_students
-- Official Student Records managed by Transport Admin (source of truth).
-- ====================================================================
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
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ====================================================================
-- Table 10: student_registrations
-- Student registration details linked to official record & user account by IDs.
-- ====================================================================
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

-- ====================================================================
-- Table 11: student_verification_otps
-- Hashed one-time verification codes for secure student registration.
-- ====================================================================
CREATE TABLE IF NOT EXISTS student_verification_otps (
    id INT AUTO_INCREMENT PRIMARY KEY,
    official_student_id INT NOT NULL,
    otp_hash VARCHAR(255) NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    used BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_otp_official_student FOREIGN KEY (official_student_id)
        REFERENCES official_college_students(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ====================================================================
-- Table 12: student_fee_payments
-- College fee payment submissions & screenshots routed by department.
-- ====================================================================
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

-- ====================================================================
-- Table 13: admins
-- Admin & exclusive Super Admin authorization, approval, and RBAC audit.
-- ====================================================================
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

-- ====================================================================
-- Table 14: trip_route_changes
-- Audit history of automatic route deviations, OSRM reroutes & admin stop adjustments.
-- (Note: routes.original_route_geometry and trips.active_route_geometry /
--  route_version / route_deviation_status / next_required_stop_id / last_gps_update
--  are migrated idempotently at startup without touching master route rows.)
-- ====================================================================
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

import time
import math
import random
import os
import sys

# Connect to college_bus_tracker database
def get_db():
    import pymysql
    return pymysql.connect(
        host='localhost',
        user='root',
        password='123456',
        database='college_bus_tracker',
        autocommit=True
    )

def interpolate_points(stops, steps_per_segment=10):
    if not stops:
        return []
    if len(stops) == 1:
        return [stops[0]]
    points = []
    for i in range(len(stops) - 1):
        p1 = stops[i]
        p2 = stops[i + 1]
        for s in range(steps_per_segment):
            t = s / float(steps_per_segment)
            lat = p1[0] + (p2[0] - p1[0]) * t
            lon = p1[1] + (p2[1] - p1[1]) * t
            points.append((lat, lon))
    points.append(stops[-1])
    return points

def calculate_bearing(lat1, lon1, lat2, lon2):
    y = math.sin(math.radians(lon2 - lon1)) * math.cos(math.radians(lat2))
    x = math.cos(math.radians(lat1)) * math.sin(math.radians(lat2)) - \
        math.sin(math.radians(lat1)) * math.cos(math.radians(lat2)) * math.cos(math.radians(lon2 - lon1))
    bearing = math.degrees(math.atan2(y, x))
    return (bearing + 360) % 360

# Cache of dynamically loaded route trajectories from DB bus_stops
trajectory_cache = {}
trip_indices = {}

def get_trajectory_for_route(cur, route_id):
    cur.execute(
        "SELECT latitude, longitude FROM bus_stops WHERE route_id = %s ORDER BY stop_order ASC",
        (route_id,)
    )
    rows = cur.fetchall()
    stops = [(float(r[0]), float(r[1])) for r in rows if r[0] is not None and r[1] is not None]
    if stops:
        # Adapt step density so longer 26-stop routes & shorter 6-stop routes both move smoothly
        steps = 6 if len(stops) >= 18 else (10 if len(stops) >= 10 else 15)
        traj = interpolate_points(stops, steps_per_segment=steps)
        trajectory_cache[route_id] = traj
        return traj
    return trajectory_cache.get(route_id, [])

def run_loop():
    print("[Telemetry Runner] Dynamic DB Route Telemetry Loop Started.")
    cycle = 0
    while True:
        try:
            conn = get_db()
            with conn.cursor() as cur:
                cur.execute("SELECT id, bus_id, route_id FROM trips WHERE status = 'active'")
                active_trips = cur.fetchall()

                for trip_id, bus_id, route_id in active_trips:
                    if route_id not in trajectory_cache or cycle % 20 == 0:
                        traj = get_trajectory_for_route(cur, route_id)
                    else:
                        traj = trajectory_cache[route_id]

                    if not traj:
                        continue

                    idx = trip_indices.get(trip_id, 0) % len(traj)
                    p_curr = traj[idx]
                    p_next = traj[(idx + 1) % len(traj)]

                    heading = calculate_bearing(p_curr[0], p_curr[1], p_next[0], p_next[1])
                    speed = round(random.uniform(36.0, 52.0), 1)

                    cur.execute("""
                        INSERT INTO bus_locations (trip_id, bus_id, latitude, longitude, speed, heading, timestamp)
                        VALUES (%s, %s, %s, %s, %s, %s, NOW())
                    """, (trip_id, bus_id, p_curr[0], p_curr[1], speed, heading))

                    cur.execute("""
                        DELETE FROM bus_locations 
                        WHERE trip_id = %s AND id < (SELECT min_id FROM (SELECT MAX(id) - 30 AS min_id FROM bus_locations WHERE trip_id = %s) AS tmp)
                    """, (trip_id, trip_id))

                    trip_indices[trip_id] = (idx + 1) % len(traj)

            conn.close()
        except Exception as err:
            print("[Telemetry Runner Error]:", err)

        cycle += 1
        time.sleep(3.0)

if __name__ == '__main__':
    # This runner writes simulated route coordinates into bus_locations. Keep it OFF
    # during real phone-GPS testing so simulated points cannot replace driver GPS.
    if os.environ.get('TRANSITX_ENABLE_SIMULATED_GPS', '').strip().lower() not in ('1', 'true', 'yes'):
        print('[Telemetry Runner] Disabled. Set TRANSITX_ENABLE_SIMULATED_GPS=true only for a dedicated simulation test.')
        sys.exit(0)
    run_loop()

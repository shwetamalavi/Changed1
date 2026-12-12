@echo off
echo === 1. Driver Login ===
curl.exe -s -c cookies.txt -d "username=driver1&password=driver123" http://localhost:5000/login -o NUL
echo Driver Login Done.

echo === 2. Start Trip with JSON ===
curl.exe -s -b cookies.txt -H "Content-Type: application/json" -d "{\"bus_id\": 1, \"route_id\": 1, \"notes\": \"Morning Route\"}" http://localhost:5000/driver/start-trip
echo.

echo === 3. Send Real GPS Coordinates ===
curl.exe -s -b cookies.txt -H "Content-Type: application/json" -d "{\"trip_id\": 7, \"bus_id\": 1, \"latitude\": 13.9450, \"longitude\": 75.5520, \"speed\": 32.5, \"heading\": 90.0}" http://localhost:5000/driver/update-location
echo.

echo === 4. Student Bus Location API ===
curl.exe -s http://localhost:5000/api/buses/1/location
echo.

echo === 5. Check Bus Stops for Bus 1 ===
curl.exe -s http://localhost:5000/api/buses/1/stops
echo.

echo === 6. Admin Active Fleet API ===
curl.exe -s http://localhost:5000/api/admin/active-fleet-locations
echo.

package edu.pesit.bustracker;

import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.dao.TripDao;
import edu.pesit.bustracker.model.BusStop;
import edu.pesit.bustracker.model.Route;
import edu.pesit.bustracker.model.Trip;
import edu.pesit.bustracker.service.DynamicRoutingService;
import edu.pesit.bustracker.service.HaversineService;
import edu.pesit.bustracker.service.RoutingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DynamicRoutingServiceTests {

    private RouteDao routeDao;
    private TripDao tripDao;
    private HaversineService haversineService;
    private Route testRoute;
    private AtomicReference<Trip> storedTrip;

    private static BusStop makeStop(int id, int order, String name, double lat, double lon) {
        BusStop s = new BusStop();
        s.setId(id);
        s.setRouteId(10);
        s.setStopOrder(order);
        s.setStopName(name);
        s.setLatitude(BigDecimal.valueOf(lat));
        s.setLongitude(BigDecimal.valueOf(lon));
        return s;
    }

    @BeforeEach
    void setup() {
        routeDao = mock(RouteDao.class);
        tripDao = mock(TripDao.class);
        haversineService = new HaversineService();

        testRoute = new Route();
        testRoute.setId(10);
        testRoute.setRouteName("Shivamogga Campus Line");
        testRoute.setStops(List.of(
                makeStop(101, 1, "KSRTC Stand", 13.9290, 75.5681),
                makeStop(102, 2, "Gopi Circle", 13.9380, 75.5520),
                makeStop(103, 3, "PESITM Campus", 13.9615, 75.5082)
        ));
        // Cached original route polyline connecting stops directly
        testRoute.setOriginalRouteGeometry("[[13.9290,75.5681],[13.9380,75.5520],[13.9615,75.5082]]");

        Trip t = new Trip();
        t.setId(500);
        t.setBusId(1);
        t.setDriverId(2);
        t.setRouteId(10);
        t.setStatus("ACTIVE");
        t.setRouteVersion(1);
        t.setRouteDeviationStatus("ON_ROUTE");
        t.setConsecutiveOffRoute(0);
        t.setConsecutiveOnRoute(0);
        storedTrip = new AtomicReference<>(t);

        when(routeDao.findById(10)).thenReturn(testRoute);
        when(tripDao.findById(500)).thenAnswer(inv -> storedTrip.get());
        doAnswer(inv -> {
            Trip cur = storedTrip.get();
            cur.setActiveRouteGeometry(inv.getArgument(1));
            cur.setRouteVersion(inv.getArgument(2));
            cur.setRouteDeviationStatus(inv.getArgument(3));
            cur.setConsecutiveOffRoute(inv.getArgument(4));
            cur.setConsecutiveOnRoute(inv.getArgument(5));
            cur.setNextRequiredStopId(inv.getArgument(6));
            cur.setRerouteReason(inv.getArgument(7));
            return null;
        }).when(tripDao).updateDynamicRouteState(
                anyInt(), any(), anyInt(), anyString(), anyInt(), anyInt(), any(), any(), anyBoolean());
    }

    @Test
    void testCoarseAccuracyIgnoredAndThreeConsecutiveReadingsTriggerRerouteAndReturnRestores() {
        RoutingService mockRouting = spy(new RoutingService(haversineService));
        List<double[]> fakeAltCoords = List.of(
                new double[]{13.9520, 75.5650},
                new double[]{13.9380, 75.5520},
                new double[]{13.9615, 75.5082}
        );
        doReturn(new RoutingService.RoadPathResult(
                true, fakeAltCoords,
                "[[13.9520,75.5650],[13.9380,75.5520],[13.9615,75.5082]]",
                7.4, 15.0, 2.1, 4.5, "osrm"
        )).when(mockRouting).fetchRoadRouteGeometry(anyList());

        DynamicRoutingService service = new DynamicRoutingService(mockRouting, haversineService, routeDao, tripDao);

        // Coarse >300m reading far off-route must NOT trigger reroute or increment off-route counter
        Trip afterCoarse = service.processLiveGpsUpdate(storedTrip.get(), 13.9520, 75.5650, 450.0);
        assertEquals("ON_ROUTE", afterCoarse.getRouteDeviationStatus());
        assertEquals(0, afterCoarse.getConsecutiveOffRoute());

        // Readings 1 and 2 off-route stay ON_ROUTE
        Trip afterOff1 = service.processLiveGpsUpdate(storedTrip.get(), 13.9520, 75.5650, 15.0);
        assertEquals("ON_ROUTE", afterOff1.getRouteDeviationStatus());
        assertEquals(1, afterOff1.getConsecutiveOffRoute());

        Trip afterOff2 = service.processLiveGpsUpdate(storedTrip.get(), 13.9521, 75.5648, 15.0);
        assertEquals("ON_ROUTE", afterOff2.getRouteDeviationStatus());
        assertEquals(2, afterOff2.getConsecutiveOffRoute());

        // Reading 3 off-route confirms diversion -> REROUTED v2 without altering testRoute.getStops()
        Trip afterOff3 = service.processLiveGpsUpdate(storedTrip.get(), 13.9522, 75.5645, 15.0);
        assertEquals("REROUTED", afterOff3.getRouteDeviationStatus());
        assertEquals(2, afterOff3.getRouteVersion());
        assertNotNull(afterOff3.getActiveRouteGeometry());
        assertEquals(3, testRoute.getStops().size());

        // Two consecutive readings back on planned corridor restore ON_ROUTE
        service.processLiveGpsUpdate(storedTrip.get(), 13.9381, 75.5519, 12.0);
        Trip restored = service.processLiveGpsUpdate(storedTrip.get(), 13.9410, 75.5465, 12.0);
        assertEquals("ON_ROUTE", restored.getRouteDeviationStatus());
        assertNull(restored.getActiveRouteGeometry());
        assertEquals(3, restored.getRouteVersion());
    }

    @Test
    void testRoutingServiceFailureDoesNotStopGpsAndFlagsRoutingUnavailable() {
        RoutingService failingOsrmService = new RoutingService(haversineService);
        failingOsrmService.setOsrmBaseUrl("http://127.0.0.1:59999");

        DynamicRoutingService service = new DynamicRoutingService(failingOsrmService, haversineService, routeDao, tripDao);

        // Send 3 accurate off-route points while OSRM is unreachable
        service.processLiveGpsUpdate(storedTrip.get(), 13.9520, 75.5650, 12.0);
        service.processLiveGpsUpdate(storedTrip.get(), 13.9521, 75.5649, 12.0);
        Trip res = service.processLiveGpsUpdate(storedTrip.get(), 13.9522, 75.5648, 12.0);

        assertEquals("ROUTING_UNAVAILABLE", res.getRouteDeviationStatus());
        assertNull(res.getActiveRouteGeometry());
        verify(tripDao, times(3)).updateLastGpsUpdate(500);
        verify(tripDao, atLeastOnce()).recordRouteChange(
                eq(500), anyInt(), eq("ROUTING_UNAVAILABLE"), anyString(), any(), any(), any(), isNull());
    }
}

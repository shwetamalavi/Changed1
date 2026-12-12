package edu.pesit.bustracker;

import edu.pesit.bustracker.service.GoogleMapsService;
import edu.pesit.bustracker.service.HaversineService;
import edu.pesit.bustracker.service.ReverseGeocodingService;
import edu.pesit.bustracker.service.RoutingService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GoogleMapsServiceTests {

    @Test
    void testDecodeGoogleEncodedPolyline() {
        RoutingService routingService = new RoutingService(new HaversineService());
        ReverseGeocodingService rev = Mockito.mock(ReverseGeocodingService.class);
        GoogleMapsService service = new GoogleMapsService(routingService, rev);

        // Standard Google Encoded Polyline sample "_p~iF~ps|U_ulLnnqC_mqNvxq`@" -> (38.5,-120.2), (40.7,-120.95), (43.252,-126.453)
        List<double[]> pts = service.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@");
        assertEquals(3, pts.size());
        assertEquals(38.5, pts.get(0)[0], 0.0001);
        assertEquals(-120.2, pts.get(0)[1], 0.0001);
        assertEquals(40.7, pts.get(1)[0], 0.0001);
        assertEquals(-120.95, pts.get(1)[1], 0.0001);
        assertEquals(43.252, pts.get(2)[0], 0.0001);
        assertEquals(-126.453, pts.get(2)[1], 0.0001);
    }

    @Test
    void testDynamicRouteFallbackNeverProducesStaticFakeWhenOsrmUnreachable() {
        RoutingService failingOsrm = new RoutingService(new HaversineService());
        failingOsrm.setOsrmBaseUrl("http://127.0.0.1:59999");
        GoogleMapsService service = new GoogleMapsService(failingOsrm, Mockito.mock(ReverseGeocodingService.class));

        assertFalse(service.isGoogleApiConfigured());
        RoutingService.RoadPathResult res = service.computeDynamicRoute(13.9290, 75.5681, 13.9615, 75.5082);
        assertFalse(res.success);
        assertTrue(res.coordinatesLatLon == null || res.coordinatesLatLon.isEmpty());
    }
}

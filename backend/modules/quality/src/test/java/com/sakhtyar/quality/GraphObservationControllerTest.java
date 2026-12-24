package com.sakhtyar.quality;
import com.sakhtyar.config.GraphConnectivity;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class GraphObservationControllerTest {
 @Test void deniesAnonymousAndTester() {
   GraphConnectivity g=mock(GraphConnectivity.class); var c=new GraphObservationController(g);
   assertThrows(ResponseStatusException.class,()->c.observe(null));
   var a=new UsernamePasswordAuthenticationToken("test","",List.of(new SimpleGrantedAuthority("USER_MANAGE"),new SimpleGrantedAuthority("ROLE_TESTER")));
   assertThrows(ResponseStatusException.class,()->c.observe(a)); verifyNoInteractions(g);
 }
 @Test void authorizedReadOnly() {
   GraphConnectivity g=mock(GraphConnectivity.class); when(g.status()).thenReturn("UNAVAILABLE");
   var a=new UsernamePasswordAuthenticationToken("admin","",List.of(new SimpleGrantedAuthority("USER_MANAGE")));
   assertEquals("UNAVAILABLE",new GraphObservationController(g).observe(a).get("state"));
 }
}

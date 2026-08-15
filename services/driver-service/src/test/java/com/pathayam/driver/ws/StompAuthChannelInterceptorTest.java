package com.pathayam.driver.ws;

import com.pathayam.driver.domain.DriverTripHistory;
import com.pathayam.driver.domain.TripHistoryStatus;
import com.pathayam.driver.repo.DriverTripHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.when;

class StompAuthChannelInterceptorTest {

    @Mock
    private DriverTripHistoryRepository driverTripHistoryRepository;
    @Mock
    private ObjectProvider<JwtDecoder> jwtDecoderProvider;

    private StompAuthChannelInterceptor interceptor;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        interceptor = new StompAuthChannelInterceptor("dev", jwtDecoderProvider, driverTripHistoryRepository);
    }

    private Message<byte[]> connectMessage(String userIdHeader) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        if (userIdHeader != null) {
            accessor.setNativeHeader("X-User-Id", userIdHeader);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private Message<byte[]> subscribeMessage(String destination, String principalName) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(destination);
        if (principalName != null) {
            accessor.setUser(new StompPrincipal(principalName));
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    @Test
    void connectWithNoCredentialsIsRejected() {
        // edge case B52
        assertThatThrownBy(() -> interceptor.preSend(connectMessage(null), null))
                .isInstanceOf(StompAuthorizationException.class);
    }

    @Test
    void connectWithValidDevHeaderSucceeds() {
        assertThatNoException().isThrownBy(() ->
                interceptor.preSend(connectMessage(UUID.randomUUID().toString()), null));
    }

    @Test
    void subscribeToSomeoneElsesTripIsRejected() {
        // edge case B51
        UUID tripId = UUID.randomUUID();
        UUID theRider = UUID.randomUUID();
        UUID theDriver = UUID.randomUUID();
        UUID thirdParty = UUID.randomUUID();
        DriverTripHistory history = new DriverTripHistory(tripId, theDriver, theRider, TripHistoryStatus.ONGOING);
        when(driverTripHistoryRepository.findById(tripId)).thenReturn(Optional.of(history));

        String destination = "/topic/trip/" + tripId + "/driver-location";
        assertThatThrownBy(() -> interceptor.preSend(subscribeMessage(destination, thirdParty.toString()), null))
                .isInstanceOf(StompAuthorizationException.class);
    }

    @Test
    void subscribeAsTheTripsRiderSucceeds() {
        UUID tripId = UUID.randomUUID();
        UUID theRider = UUID.randomUUID();
        UUID theDriver = UUID.randomUUID();
        DriverTripHistory history = new DriverTripHistory(tripId, theDriver, theRider, TripHistoryStatus.ONGOING);
        when(driverTripHistoryRepository.findById(tripId)).thenReturn(Optional.of(history));

        String destination = "/topic/trip/" + tripId + "/driver-location";
        assertThatNoException().isThrownBy(() ->
                interceptor.preSend(subscribeMessage(destination, theRider.toString()), null));
    }

    @Test
    void subscribeAsTheTripsDriverSucceeds() {
        UUID tripId = UUID.randomUUID();
        UUID theRider = UUID.randomUUID();
        UUID theDriver = UUID.randomUUID();
        DriverTripHistory history = new DriverTripHistory(tripId, theDriver, theRider, TripHistoryStatus.ONGOING);
        when(driverTripHistoryRepository.findById(tripId)).thenReturn(Optional.of(history));

        String destination = "/topic/trip/" + tripId + "/driver-location";
        assertThatNoException().isThrownBy(() ->
                interceptor.preSend(subscribeMessage(destination, theDriver.toString()), null));
    }
}

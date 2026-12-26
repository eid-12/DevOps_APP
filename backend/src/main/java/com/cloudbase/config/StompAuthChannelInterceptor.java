package com.cloudbase.config;

import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.UserRole;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.repository.ProjectRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.JwtService;
import io.jsonwebtoken.Claims;
import org.springframework.lang.NonNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * STOMP CONNECT requires a session JWT. SUBSCRIBE is limited to services the user can see.
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    /** deployments/logs are per service; services carries the status of every service in one project. */
    private static final Pattern TOPIC = Pattern.compile("^/topic/(deployments|logs|services|users)/([A-Za-z0-9_-]+)$");

    /** Open live connections per account (a few tabs and devices need far fewer). */
    static final int MAX_SESSIONS_PER_USER = 20;

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final ServiceRepository serviceRepository;
    private final ProjectRepository projectRepository;
    /** Session id -> authentication from CONNECT; the broker's outbound messages carry only the session id. */
    private final Map<String, UsernamePasswordAuthenticationToken> sessions = new ConcurrentHashMap<>();

    public StompAuthChannelInterceptor(
            JwtService jwtService,
            UserRepository userRepository,
            ServiceRepository serviceRepository,
            ProjectRepository projectRepository
    ) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.serviceRepository = serviceRepository;
        this.projectRepository = projectRepository;
    }

    @Override
    public Message<?> preSend(@NonNull Message<?> message, @NonNull MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            Claims claims = authenticate(accessor);
            UserEntity user = currentUser(claims.getSubject());
            // Every open socket costs memory and per-event checks: one account cannot hold an unbounded number.
            long open = sessions.values().stream()
                    .filter(a -> a.getPrincipal() instanceof UserEntity u && u.getId().equals(user.getId()))
                    .count();
            if (open >= MAX_SESSIONS_PER_USER) {
                throw new IllegalArgumentException("Too many live connections for this account. Close some tabs and reload.");
            }
            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                    user,
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))
            );
            auth.setDetails(new SessionGrant(claims.getExpiration(), claims));
            accessor.setUser(auth);
            if (accessor.getSessionId() != null) sessions.put(accessor.getSessionId(), auth);
            return message;
        }
        if (StompCommand.DISCONNECT.equals(accessor.getCommand()) && accessor.getSessionId() != null) {
            sessions.remove(accessor.getSessionId());
            return message;
        }
        if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            authorizeSubscribe(accessor);
        }
        // This endpoint only streams server events; clients may not impersonate the event publisher.
        if (StompCommand.SEND.equals(accessor.getCommand())) {
            throw new IllegalArgumentException("Client event publishing is not supported");
        }
        return message;
    }

    /** What a session was granted at CONNECT: rechecked on every delivery. */
    private record SessionGrant(Date expires, Claims claims) {}

    private Claims authenticate(StompHeaderAccessor accessor) {
        String token = sessionToken(accessor);
        if (token == null || token.isBlank() || !jwtService.isTokenValid(token)) {
            throw new IllegalArgumentException("WebSocket authentication required");
        }
        Claims claims = jwtService.parseToken(token);
        String purpose = claims.get("purpose", String.class);
        if (purpose != null && !purpose.isBlank()) {
            throw new IllegalArgumentException("WebSocket authentication required");
        }
        UserEntity user = currentUser(claims.getSubject());
        if (!jwtService.isCurrentSession(claims, user.getSessionVersion())) {
            throw new IllegalArgumentException("WebSocket authentication required");
        }
        return claims;
    }

    private static String sessionToken(StompHeaderAccessor accessor) {
        String header = firstHeader(accessor, "Authorization");
        if (header == null || header.isBlank()) {
            header = firstHeader(accessor, "authorization");
        }
        String token = firstHeader(accessor, "token");
        if (header != null && header.startsWith("Bearer ")) {
            token = header.substring(7).trim();
        }
        return token;
    }

    private UserEntity currentUser(String id) {
        UserEntity user = userRepository.findById(id).orElse(null);
        if (user == null || user.getAccountStatus() != AccountStatus.ACTIVE || !user.isEmailVerified()) {
            throw new IllegalArgumentException("WebSocket authentication required");
        }
        return user;
    }

    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        authorizeDestination(accessor.getUser(), accessor.getDestination());
    }

    private void authorizeDestination(Principal principal, String destination) {
        if (!(principal instanceof UsernamePasswordAuthenticationToken auth)
                || !(auth.getPrincipal() instanceof UserEntity connectedUser)
                || !(auth.getDetails() instanceof SessionGrant grant) || !grant.expires().after(new Date())) {
            throw new IllegalArgumentException("WebSocket authentication required");
        }
        UserEntity user = currentUser(connectedUser.getId());
        if (!jwtService.isCurrentSession(grant.claims(), user.getSessionVersion())) {
            throw new IllegalArgumentException("WebSocket authentication required");
        }
        if (destination == null) {
            throw new IllegalArgumentException("Invalid subscription");
        }
        Matcher match = TOPIC.matcher(destination);
        if (!match.matches()) {
            throw new IllegalArgumentException("Invalid subscription");
        }
        String id = match.group(2);
        if ("users".equals(match.group(1))) {
            // A personal inbox channel: its owner only, admins included in that rule.
            if (!user.getId().equals(id)) {
                throw new IllegalArgumentException("Invalid subscription");
            }
            return;
        }
        String ownerId;
        if ("services".equals(match.group(1))) {
            ownerId = projectRepository.findById(id).map(ProjectEntity::getOwnerId).orElse(null);
        } else {
            ServiceEntity service = serviceRepository.findByIdWithProject(id).orElse(null);
            ownerId = service == null || service.getProject() == null ? null : service.getProject().getOwnerId();
        }
        if (ownerId == null) {
            throw new IllegalArgumentException("Invalid subscription");
        }
        if (user.getRole() == UserRole.ADMIN) {
            return;
        }
        if (!user.getId().equals(ownerId)) {
            throw new IllegalArgumentException("Invalid subscription");
        }
    }

    /** Recheck existing subscriptions as well: suspension, expiry and role changes take effect on delivery. */
    public Message<?> guardOutbound(Message<?> message) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.wrap(message);
        if (accessor.getMessageType() != SimpMessageType.MESSAGE) return message;
        // The simple broker copies the publisher's headers, not the subscriber's user: resolve it by session.
        Principal subscriber = accessor.getSessionId() != null ? sessions.get(accessor.getSessionId()) : null;
        try {
            authorizeDestination(subscriber, accessor.getDestination());
            return message;
        } catch (RuntimeException denied) {
            // Replace the event with an ERROR frame: Spring closes the WebSocket after sending one.
            if (accessor.getSessionId() != null) sessions.remove(accessor.getSessionId());
            StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
            error.setSessionId(accessor.getSessionId());
            error.setMessage("Session is no longer authorized");
            return MessageBuilder.createMessage(new byte[0], error.getMessageHeaders());
        }
    }

    /** The authentication a session got at CONNECT (tests). */
    Principal sessionUser(String sessionId) {
        return sessions.get(sessionId);
    }

    /** Sessions currently holding a CONNECT authentication (for leak checks). */
    int connectedSessionCount() {
        return sessions.size();
    }

    private static String firstHeader(StompHeaderAccessor accessor, String name) {
        String value = accessor.getFirstNativeHeader(name);
        return value == null ? null : value.trim();
    }
}

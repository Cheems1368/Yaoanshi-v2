package com.medicine.api.controller;

import com.medicine.api.dto.notification.AppNotificationSocketTicketResponse;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.model.CommonResult;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.notification.AppNotificationSocketTicketService;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/app-api/notifications")
public class AppNotificationController {

    private final AppNotificationSocketTicketService socketTicketService;
    private final com.medicine.service.auth.AppPatientService patients;
    private final com.medicine.repository.notification.NotificationLogMapper notifications;

    public AppNotificationController(AppNotificationSocketTicketService socketTicketService,
            com.medicine.service.auth.AppPatientService patients,
            com.medicine.repository.notification.NotificationLogMapper notifications) {
        this.socketTicketService = socketTicketService;
        this.patients = patients;
        this.notifications = notifications;
    }

    @PostMapping("/socket-ticket")
    public CommonResult<AppNotificationSocketTicketResponse> createSocketTicket(Authentication authentication) {
        if (!(authentication.getCredentials() instanceof String token) || !StringUtils.hasText(token)) {
            throw new BusinessException(401, "UNAUTHORIZED");
        }

        JwtClaims claims = authentication.getDetails() instanceof JwtClaims jwtClaims ? jwtClaims : null;
        AppNotificationSocketTicketService.Ticket ticket = socketTicketService.issue(
                token,
                claims == null ? null : claims.getExpiresAt()
        );
        if (ticket == null) {
            throw new BusinessException(401, "UNAUTHORIZED");
        }

        AppNotificationSocketTicketResponse response = new AppNotificationSocketTicketResponse();
        response.setTicket(ticket.value());
        response.setExpiresInSeconds(ticket.expiresInSeconds());
        return CommonResult.ok(response);
    }

    @org.springframework.web.bind.annotation.GetMapping("/inbox")
    public CommonResult<com.medicine.api.dto.notification.NotificationInboxDTO> inbox(Authentication authentication,
            @org.springframework.web.bind.annotation.RequestParam(required = false) Long afterId) {
        var account = patients.requireAppAccount(authentication.getName());
        if (afterId == null) return CommonResult.ok(new com.medicine.api.dto.notification.NotificationInboxDTO(
                java.util.List.of(), notifications.appAnchor(1L, account.getId()), false));
        if (afterId < 0) throw new BusinessException(400, "BAD_REQUEST");
        var rows = notifications.appInbox(1L, account.getId(), afterId);
        var page = rows.stream().limit(100).toList();
        var items = page.stream().map(log -> new com.medicine.api.dto.notification.NotificationInboxDTO.Item(
                log.getId(), log.getBusinessId(), log.getBusinessType(),
                log.getCreateTime().toInstant(java.time.ZoneOffset.UTC).toString())).toList();
        long cursor = page.isEmpty() ? afterId : page.get(page.size() - 1).getId();
        return CommonResult.ok(new com.medicine.api.dto.notification.NotificationInboxDTO(items, cursor, rows.size() > 100));
    }
}

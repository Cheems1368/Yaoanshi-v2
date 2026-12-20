package com.medicine.service.helporder;

import com.medicine.api.dto.helporder.HelpOrderDTO;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.domain.helporder.HelpOrder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

public final class HelpOrderServicePolicy {
    private static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalTime START = LocalTime.of(8, 30);
    private static final LocalTime END = LocalTime.of(17, 30);
    private static final String HOURS = "服务时间为北京时间周一至周五 08:30–17:30。";
    private static final String OUTSIDE_NOTICE = "当前为非服务时间，仍可提交。将从下一服务时段起计算首响时限。";
    public static final String EMERGENCY_GUIDANCE = "请立即寻求线下急救或拨打 120，勿等待线上回复。";

    private HelpOrderServicePolicy() {}

    public static boolean canViewAsPharmacist(HelpOrder order, Long pharmacistId) {
        if (order.getResponsiblePharmacistId() != null) {
            return pharmacistId.equals(order.getResponsiblePharmacistId());
        }
        return order.getCurrentHandlerId() == null
                || ("PHARMACIST".equals(order.getCurrentHandlerType()) && pharmacistId.equals(order.getCurrentHandlerId()));
    }

    public static boolean canViewAsDoctor(HelpOrder order, Long doctorId) {
        if (order.getAssignedDoctorId() != null) {
            return doctorId.equals(order.getAssignedDoctorId());
        }
        if (!"WAITING_DOCTOR".equals(order.getStatus()) && !"DOCTOR_IN_PROGRESS".equals(order.getStatus())) {
            return false;
        }
        return order.getCurrentHandlerId() == null
                || ("DOCTOR".equals(order.getCurrentHandlerType()) && doctorId.equals(order.getCurrentHandlerId()));
    }

    public record ServiceWindow(boolean open, String notice, String nextOpensAt, long untilChangeMillis) {}

    public static ServiceWindow serviceWindow(LocalDateTime utc) {
        ZonedDateTime local = inServiceZone(utc);
        boolean open = withinHours(local);
        ZonedDateTime nextChange = open ? local.toLocalDate().atTime(END).atZone(SERVICE_ZONE) : nextServiceTime(local);
        return new ServiceWindow(open, open ? HOURS : HOURS + OUTSIDE_NOTICE,
                open ? null : nextChange.toInstant().toString(), Duration.between(local, nextChange).toMillis());
    }

    public static void startPharmacistWindow(HelpOrder order, LocalDateTime now) {
        if (order.isOfflineEmergency()) return;
        order.setSubmittedOutsideServiceHours(!withinHours(inServiceZone(now)));
        order.setPharmacistResponseDueAt(responseDueAt(now, 2));
    }

    public static void startDoctorWindow(HelpOrder order, LocalDateTime now) {
        order.setDoctorResponseDueAt(responseDueAt(now, 4));
    }

    public static void recordResponse(HelpOrder order, String role, LocalDateTime now) {
        if ("PHARMACIST".equals(role) && order.getPharmacistFirstRespondedAt() == null) {
            order.setPharmacistFirstRespondedAt(now);
        }
        if ("DOCTOR".equals(role) && order.getDoctorFirstRespondedAt() == null) {
            order.setDoctorFirstRespondedAt(now);
        }
        if (order.getFirstRespondedAt() == null) {
            order.setFirstRespondedAt(now);
        }
    }

    public static void requireOrdinaryWorkflow(HelpOrder order) {
        if (order.isOfflineEmergency()) {
            throw new BusinessException(ErrorCode.HELP_ORDER_OFFLINE_EMERGENCY.getCode(),
                    ErrorCode.HELP_ORDER_OFFLINE_EMERGENCY.getMessage());
        }
    }

    public static void applyTiming(HelpOrderDTO dto, HelpOrder order) {
        LocalDateTime pharmacist = order.getPharmacistFirstRespondedAt();
        LocalDateTime doctor = order.getDoctorFirstRespondedAt();
        LocalDateTime first = pharmacist == null || doctor != null && doctor.isBefore(pharmacist) ? doctor : pharmacist;
        dto.setFirstRespondedAt(instant(first));
        dto.setPharmacistFirstRespondedAt(instant(pharmacist));
        dto.setDoctorFirstRespondedAt(instant(doctor));
        dto.setPharmacistResponseDueAt(instant(order.getPharmacistResponseDueAt()));
        dto.setDoctorResponseDueAt(instant(order.getDoctorResponseDueAt()));
        dto.setSubmittedOutsideServiceHours(order.getSubmittedOutsideServiceHours());
        dto.setServiceNotice(order.isOfflineEmergency()
                ? EMERGENCY_GUIDANCE
                : Boolean.TRUE.equals(order.getSubmittedOutsideServiceHours())
                ? "提交时为非服务时间，首响时限从下一服务时段起计算。" : null);
        dto.setResolutionNote(order.getResolutionNote());
    }

    static LocalDateTime responseDueAt(LocalDateTime utc, int workingHours) {
        ZonedDateTime cursor = nextServiceTime(inServiceZone(utc));
        Duration remaining = Duration.ofHours(workingHours);
        while (true) {
            ZonedDateTime close = cursor.toLocalDate().atTime(END).atZone(SERVICE_ZONE);
            Duration available = Duration.between(cursor, close);
            if (remaining.compareTo(available) <= 0) {
                return cursor.plus(remaining).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            }
            remaining = remaining.minus(available);
            cursor = nextServiceTime(close);
        }
    }

    private static String instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toString();
    }

    private static ZonedDateTime inServiceZone(LocalDateTime utc) {
        return utc.atZone(ZoneOffset.UTC).withZoneSameInstant(SERVICE_ZONE);
    }

    private static boolean withinHours(ZonedDateTime local) {
        return local.getDayOfWeek().getValue() <= 5
                && !local.toLocalTime().isBefore(START) && local.toLocalTime().isBefore(END);
    }

    private static ZonedDateTime nextServiceTime(ZonedDateTime local) {
        if (withinHours(local)) return local;
        var day = local.toLocalDate();
        if (!local.toLocalTime().isBefore(END)) day = day.plusDays(1);
        while (day.getDayOfWeek().getValue() > 5) day = day.plusDays(1);
        return day.atTime(START).atZone(SERVICE_ZONE);
    }
}

package com.medicine.api.controller;

import com.medicine.api.dto.identity.AcceptFamilyInvitationRequest;
import com.medicine.api.dto.identity.AppFamilyBindingDTO;
import com.medicine.common.model.CommonResult;
import com.medicine.service.auth.AppPatientService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/app-api/family-invitations")
public class AppFamilyInvitationController {
    private final AppPatientService patientService;

    public AppFamilyInvitationController(AppPatientService patientService) {
        this.patientService = patientService;
    }

    @GetMapping
    public CommonResult<List<AppFamilyBindingDTO>> list(Authentication auth) {
        return CommonResult.ok(patientService.getInvitations(auth.getName()));
    }

    @PostMapping("/{id}/accept")
    public CommonResult<AppFamilyBindingDTO> accept(@PathVariable Long id,
            @RequestBody AcceptFamilyInvitationRequest request, Authentication auth) {
        return CommonResult.ok(patientService.acceptInvitation(auth.getName(), id, request));
    }

    @PostMapping("/{id}/reject")
    public CommonResult<Boolean> reject(@PathVariable Long id, Authentication auth) {
        return CommonResult.ok(patientService.rejectInvitation(auth.getName(), id));
    }
}

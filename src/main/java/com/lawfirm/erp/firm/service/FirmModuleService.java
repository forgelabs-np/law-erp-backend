package com.lawfirm.erp.firm.service;

import com.lawfirm.erp.dto.firm.request.EnableModuleRequest;
import com.lawfirm.erp.dto.firm.response.FirmModuleResponse;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface FirmModuleService {

    FirmModuleResponse enableModuleForFirm(UUID firmId, EnableModuleRequest request);

    /**
     * Enables every active module for the firm. Every plan grants every module, so this is what a firm
     * gets when it is created, when a trial starts and when a subscription activates.
     */
    void enableAllForFirm(UUID firmId, boolean trial);

    FirmModuleResponse getModuleConfig(UUID firmId, UUID moduleId);

    List<FirmModuleResponse> getFirmModules(UUID firmId);

    List<FirmModuleResponse> getMyEnabledModules();

    boolean isModuleEnabled(UUID firmId, String moduleCode);

    Map<String, Boolean> resolveEnabledModules(UUID firmId);
}

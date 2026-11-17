package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.modules.subscription.dto.request.ConvertSubscriptionRequest;
import com.lawfirm.erp.modules.subscription.dto.request.StartTrialRequest;
import com.lawfirm.erp.modules.subscription.dto.response.TrialResponse;

import java.util.UUID;

public interface SubscriptionService {

    TrialResponse startTrial(UUID firmId, StartTrialRequest request);

    TrialResponse getTrial(UUID firmId);

    void extendTrial(UUID firmId, int additionalDays);

    TrialResponse convert(UUID firmId, ConvertSubscriptionRequest request);
}

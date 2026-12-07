package com.opsassistant.infrastructure.ai;

import com.opsassistant.domain.ai.AiCapability;
import com.opsassistant.domain.ai.AiTestErrorType;

public class AiException extends RuntimeException {
    private final AiCapability capability;
    private final AiTestErrorType errorType;
    private final String userMessage;
    private final String technicalDetail;

    public AiException(AiCapability capability, AiTestErrorType errorType,
                       String userMessage, String technicalDetail, Throwable cause) {
        super(userMessage, cause);
        this.capability = capability;
        this.errorType = errorType;
        this.userMessage = userMessage;
        this.technicalDetail = technicalDetail;
    }

    public AiException(AiCapability capability, AiTestErrorType errorType,
                       String userMessage, String technicalDetail) {
        this(capability, errorType, userMessage, technicalDetail, null);
    }

    public AiCapability getCapability() { return capability; }
    public AiTestErrorType getErrorType() { return errorType; }
    public String getUserMessage() { return userMessage; }
    public String getTechnicalDetail() { return technicalDetail; }
}

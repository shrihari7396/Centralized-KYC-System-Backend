package org.rbi.kyc.commons.constants;

public final class KafkaConstants {
    private KafkaConstants() {}

    public static final String CONSENT_REQUEST_TOPIC = "consent-request-topic";
    public static final String CONSENT_RESPONSE_TOPIC = "consent-response-topic";
    public static final String KYC_DATA_TOPIC = "kyc-data-topic";
    public static final String KYC_VERIFICATION_SUCCESS_TOPIC = "kyc-verification-success";
    public static final String DIGILOCKER_DATA_FETCHED_TOPIC = "digilocker-data-fetched";
    public static final String OTP_CREATED_TOPIC = "userservice-otp-topic";
    public static final String KYC_VERIFICATION_SUCCESS = KYC_VERIFICATION_SUCCESS_TOPIC;
    public static final String KAFKA_GROUP_ID = "kyc-management-group";

    public static final String CONSENT_OTP_TOPIC = "consent-otp-topic";
    public static final String USERSERVICE_OTP_TOPIC = "userservice-otp-topic";
    public static final String BANKSERVICE_OTP_TOPIC = "bankservice-otp-topic";
    public static final String DIGILOCKER_OTP_TOPIC = "digilocker-otp-topic";
    public static final String NOTIFICATION_EVENTS_TOPIC = "notification-events-topic";

    public static final String LOG_INFO_TOPIC = "log-info";
    public static final String LOG_WARNING_TOPIC = "log-warning";
    public static final String LOG_ERROR_TOPIC = "log-error";
}

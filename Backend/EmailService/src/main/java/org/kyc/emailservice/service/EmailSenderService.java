package org.kyc.emailservice.service;

import jakarta.mail.MessagingException;
import org.rbi.kyc.commons.event.CreateOtpEvent;
import org.rbi.kyc.commons.event.KycVerificationSuccessEvent;

public interface EmailSenderService {

    void sendEmail(CreateOtpEvent event) throws MessagingException;

    void sendKycSuccessEmail(KycVerificationSuccessEvent event) throws MessagingException;
}

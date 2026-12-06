package org.rbi.kyc.commons.event;

import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NotificationEvent {
    private String notificationId;
    private String targetId;
    private String email;
    private String type;
    private String message;
    private long timestamp;
    private String actionUrl;
    private Map<String, Object> metadata;
}

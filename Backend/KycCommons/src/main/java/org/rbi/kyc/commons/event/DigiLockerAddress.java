package org.rbi.kyc.commons.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DigiLockerAddress {
    private String houseNumber;
    private String street;
    private String city;
    private String landmark;
    private String locality;
    private String district;
    private String state;
    private String country;
    private String pincode;
    private String zipCode;
}

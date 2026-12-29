package com.mockinvestment.security.domain.user.dto;

import com.mockinvestment.security.domain.user.entity.InvestmentStyle;
import com.mockinvestment.security.domain.user.entity.User;

public record MeResponse(Long userId, String email, InvestmentStyle investmentStyle) {

    public static MeResponse from(User user) {
        return new MeResponse(user.getId(), user.getEmail(), user.getInvestmentStyle());
    }
}

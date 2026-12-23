package com.zhuxing.cskb.identity.domain.model;

import com.zhuxing.cskb.common.error.BusinessException;
import com.zhuxing.cskb.common.error.ErrorCode;
import com.zhuxing.cskb.common.validation.InputLimits;
import java.text.Normalizer;
import java.util.Locale;

public final class LoginNames {
    private LoginNames() {}

    public static String normalize(String login) {
        InputLimits.text(login, 128, true);
        String value =
                Normalizer.normalize(login.strip(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        if (value.isBlank() || value.codePoints().anyMatch(Character::isISOControl))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        return InputLimits.text(value, 128, true);
    }
}

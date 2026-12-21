package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;

/** Rejection after an automatic transition, which must commit independently of the rejected command. */
class VersusDeadlineException extends DrawEventException {
    VersusDeadlineException() {
        super(ErrorCode.VERSUS_CONFLICT);
    }
}

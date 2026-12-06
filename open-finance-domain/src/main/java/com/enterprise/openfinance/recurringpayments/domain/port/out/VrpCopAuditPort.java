package com.enterprise.openfinance.recurringpayments.domain.port.out;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpCopAuditRecord;

public interface VrpCopAuditPort {

    void record(VrpCopAuditRecord audit);

    static VrpCopAuditPort noOp() {
        return audit -> {
        };
    }
}

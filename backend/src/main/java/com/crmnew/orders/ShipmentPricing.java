package com.crmnew.orders;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Allocate from immutable quote totals rather than independently rounding each shipment. */
record ShipmentPricing(BigDecimal discount,BigDecimal subtotal,BigDecimal tax) {
    static ShipmentPricing slice(SalesOrderLine quote,long before,long quantity){
        BigDecimal beforeDiscount=share(quote.discount,BigDecimal.valueOf(before),BigDecimal.valueOf(quote.quantity));
        BigDecimal afterDiscount=share(quote.discount,BigDecimal.valueOf(before+quantity),BigDecimal.valueOf(quote.quantity));
        BigDecimal beforeNet=quote.unitPrice.multiply(BigDecimal.valueOf(before)).subtract(beforeDiscount);
        BigDecimal afterNet=quote.unitPrice.multiply(BigDecimal.valueOf(before+quantity)).subtract(afterDiscount);
        BigDecimal tax=share(quote.tax,afterNet,quote.subtotal).subtract(share(quote.tax,beforeNet,quote.subtotal));
        return new ShipmentPricing(afterDiscount.subtract(beforeDiscount),afterNet.subtract(beforeNet),tax);
    }
    private static BigDecimal share(BigDecimal amount,BigDecimal through,BigDecimal base){
        return base.signum()==0?BigDecimal.ZERO.setScale(2):amount.multiply(through).divide(base,2,RoundingMode.HALF_UP);
    }
}

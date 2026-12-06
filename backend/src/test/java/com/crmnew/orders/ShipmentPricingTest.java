package com.crmnew.orders;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.math.RoundingMode;

import static org.assertj.core.api.Assertions.assertThat;

class ShipmentPricingTest {
    @Test void preventsIndependentTaxRoundingFromChangingTheQuote(){
        var line=quote(3,3,0,18);
        assertThat(line.tax).isEqualByComparingTo("0.02");
        assertThat(ShipmentPricing.slice(line,0,1).tax()).isEqualByComparingTo("0.01");
        assertThat(ShipmentPricing.slice(line,1,1).tax()).isEqualByComparingTo("0.00");
        assertThat(ShipmentPricing.slice(line,2,1).tax()).isEqualByComparingTo("0.01");
    }

    @Test void allShipmentSlicesAddExactlyToQuoteAndFreeUnitsDoNotReceiveTax(){
        for(int price=1;price<=7;price++) for(int units=1;units<=7;units++)
            for(int discount=0;discount<=price*units;discount++){
                var line=quote(price,units,discount,60);
                var totalDiscount=BigDecimal.ZERO;
                var totalNet=BigDecimal.ZERO;
                var totalTax=BigDecimal.ZERO;
                for(int i=0;i<units;i++){
                    var slice=ShipmentPricing.slice(line,i,1);
                    assertThat(slice.discount()).isBetween(BigDecimal.ZERO,line.unitPrice);
                    assertThat(slice.subtotal()).isBetween(BigDecimal.ZERO,line.unitPrice);
                    assertThat(slice.tax()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
                    if(slice.subtotal().signum()==0)assertThat(slice.tax()).isZero();
                    totalDiscount=totalDiscount.add(slice.discount());
                    totalNet=totalNet.add(slice.subtotal());
                    totalTax=totalTax.add(slice.tax());
                }
                assertThat(totalDiscount).isEqualByComparingTo(line.discount);
                assertThat(totalNet).isEqualByComparingTo(line.subtotal);
                assertThat(totalTax).isEqualByComparingTo(line.tax);
            }
    }

    private SalesOrderLine quote(int price,int quantity,int discount,int rate){
        var line=new SalesOrderLine();
        line.unitPrice=BigDecimal.valueOf(price,2);line.quantity=quantity;line.discount=BigDecimal.valueOf(discount,2);
        line.subtotal=line.unitPrice.multiply(BigDecimal.valueOf(quantity)).subtract(line.discount);
        line.tax=line.subtotal.multiply(BigDecimal.valueOf(rate,2)).setScale(2,RoundingMode.HALF_UP);
        return line;
    }
}

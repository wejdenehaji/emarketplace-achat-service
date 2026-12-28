package com.marketplace.achat.application.port.in;

import com.marketplace.achat.application.dto.CheckoutCommand;
import com.marketplace.achat.application.dto.CheckoutOutcome;

public interface SubmitCheckoutUseCase {

    CheckoutOutcome submitCheckout(CheckoutCommand command);
}

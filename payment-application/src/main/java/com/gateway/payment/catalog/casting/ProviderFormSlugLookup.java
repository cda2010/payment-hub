package com.gateway.payment.catalog.casting;

import java.util.Optional;

/**
 * Suffixe de formulaire déclaré sur le fournisseur omnicanal ({@code coris-money}).
 */
public interface ProviderFormSlugLookup {

    Optional<String> slugFor(String providerCode);
}

package com.gateway.payment.omnicanal.external;

import com.gateway.payment.catalog.casting.CatalogFormKeyNomenclature;
import com.gateway.payment.catalog.casting.ProviderFormSlugLookup;
import com.gateway.payment.configuration.api.dto.ProviderResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Optional;

/**
 * Lit {@code suffixe_formulaire} du fournisseur qui correspond au rail choisi.
 */
@Service
public class OmnicanalFormSlugLookup implements ProviderFormSlugLookup {

    private static final Logger log = LoggerFactory.getLogger(OmnicanalFormSlugLookup.class);

    private final OmnicanalProviderCatalog catalog;

    public OmnicanalFormSlugLookup(OmnicanalProviderCatalog catalog) {
        this.catalog = catalog;
    }

    @Override
    public Optional<String> slugFor(String providerCode) {
        if (!StringUtils.hasText(providerCode)) {
            return Optional.empty();
        }
        try {
            List<ProviderResponse> providers = catalog.providers();
            if (providers == null || providers.isEmpty()) {
                return Optional.empty();
            }
            return OmnicanalProviderMatch.best(providerCode, providers)
                    .map(ProviderResponse::formSlug)
                    .map(CatalogFormKeyNomenclature::slug)
                    .filter(StringUtils::hasText);
        } catch (RuntimeException ex) {
            log.debug("Suffixe formulaire indisponible pour {}: {}", providerCode, ex.getMessage());
            return Optional.empty();
        }
    }
}

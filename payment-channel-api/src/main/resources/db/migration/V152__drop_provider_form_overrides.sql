-- Les écrans spécialisés ne sont plus une ligne de binding par provider.
-- Le formKey générique reste ; le suffixe du fournisseur choisit
-- formKey-suffixe quand ce formulaire existe.
-- L'enrôlement garde ses variantes pays. Western Union n'a pas de fournisseur.

UPDATE catalog_de_service_version v
SET configuration = jsonb_set(
        v.configuration,
        '{bindings}',
        (
            SELECT COALESCE(jsonb_agg(t.b ORDER BY t.ord), '[]'::jsonb)
            FROM jsonb_array_elements(v.configuration -> 'bindings') WITH ORDINALITY AS t(b, ord)
            WHERE NOT (
                t.b ->> 'kind' = 'UI'
                AND COALESCE(t.b ->> 'providerCode', '') <> ''
                AND COALESCE(t.b ->> 'providerCode', '') <> 'WESTERN_UNION'
                AND EXISTS (
                    SELECT 1
                    FROM jsonb_array_elements(v.configuration -> 'bindings') g
                    WHERE g ->> 'step' = t.b ->> 'step'
                      AND g ->> 'kind' = 'UI'
                      AND COALESCE(g ->> 'providerCode', '') = ''
                      AND COALESCE(g ->> 'formKey', '') <> ''
                      AND (
                          t.b ->> 'formKey' = g ->> 'formKey'
                          OR t.b ->> 'formKey' LIKE g ->> 'formKey' || '-%'
                      )
                )
            )
        )
    ),
    updated_at = NOW()
FROM catalog_de_service s
WHERE v.catalog_de_service_id = s.id
  AND s.code <> 'ENROLEMENT'
  AND v.configuration ? 'bindings'
  AND EXISTS (
      SELECT 1
      FROM jsonb_array_elements(v.configuration -> 'bindings') b
      WHERE b ->> 'kind' = 'UI'
        AND COALESCE(b ->> 'providerCode', '') <> ''
        AND COALESCE(b ->> 'providerCode', '') <> 'WESTERN_UNION'
        AND EXISTS (
            SELECT 1
            FROM jsonb_array_elements(v.configuration -> 'bindings') g
            WHERE g ->> 'step' = b ->> 'step'
              AND g ->> 'kind' = 'UI'
              AND COALESCE(g ->> 'providerCode', '') = ''
              AND COALESCE(g ->> 'formKey', '') <> ''
              AND (
                  b ->> 'formKey' = g ->> 'formKey'
                  OR b ->> 'formKey' LIKE g ->> 'formKey' || '-%'
              )
        )
  );

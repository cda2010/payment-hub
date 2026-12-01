-- Miroir déclaratif du BPMN accountTransfer : une tâche prépare le récapitulatif,
-- l'approbation est décidée avant le clic, et le réveil termine le processus.
-- Les règles de plafond restent rattachées à l'étape CHECK_LIMITS, exécutée
-- à l'intérieur de PREPARE_RECAP.
UPDATE catalog_de_service_version v
SET configuration = jsonb_set(
        COALESCE(v.configuration, '{}'::jsonb),
        '{steps}',
        jsonb_build_array(
                'CAPTURE_DESTINATION',
                'VALIDATE_ACCOUNT',
                'CAPTURE_AMOUNT',
                'SELECT_SOURCE_ACCOUNT',
                'PREPARE_RECAP',
                'EVALUATE_APPROVAL',
                'CONFIRM',
                'READY_TO_TRANSFER'
        )
    ),
    updated_at = NOW()
FROM catalog_de_service s
WHERE v.catalog_de_service_id = s.id
  AND s.code = 'ACCOUNT_TRANSFER';

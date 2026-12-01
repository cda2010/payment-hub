/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package com.m2i.omnicanal.presentation.service;

import com.m2i.omnicanal.model.LigneTransaction;
import com.m2i.omnicanal.model.enumeration.PrioriteExec;
import com.m2i.omnicanal.model.enumeration.TypeTransaction;
import com.m2i.omnicanal.outils.restclient.AuthTokenInfo;
import com.m2i.omnicanal.presentation.http.PartnerHttpClient;
import com.m2i.omnicanal.outils.restclient.constants.ErreurConstants;
import com.m2i.omnicanal.outils.restclient.model.Message;
import com.m2i.omnicanal.outils.restclient.model.ResultMessage;
import com.m2i.omnicanal.presentation.domain.LigneOper;
import com.m2i.omnicanal.presentation.domain.MessageRetour;
import com.m2i.omnicanal.presentation.domain.Oper;
import com.m2i.omnicanal.presentation.repository.LigneOperationRepository;
import com.m2i.omnicanal.presentation.repository.OperationRepository;
import com.m2i.omnicanal.presentation.service.dto.LigneTransactionDTO;
import com.m2i.omnicanal.presentation.service.dto.TransactionDTO;
import com.m2i.omnicanal.presentation.service.kafka.MessageProducer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StopWatch;

/**
 *
 * @author cda
 */
@Service
public class TransactionProcessorService {

    private static final Logger log = LoggerFactory.getLogger(TransactionProcessorService.class);

    private String login;
    private String password;

    private String url;

    private String clientId;

    private String secretWord;

    private String port;
    private LigneOperationRepository ligneOperationRepository;
    private OperationRepository operationRepository;
    private final JdbcTemplate jdbc;
    MessageProducer messageProducer;
    private final MiddlewareService middlewareService;
@Autowired
private TransactionTemplate txTemplate;
    public TransactionProcessorService(MessageProducer messageProducer, @Value("${connexion.login}") String login,
            @Value("${connexion.password}") String password, @Value("${connexion.url}") String url,
            @Value("${connexion.clientId}") String clientId, @Value("${connexion.secretWord}") String secretWord, LigneOperationRepository ligneOperationRepository,
            OperationRepository operationRepository, MiddlewareService middlewareService, JdbcTemplate jdbc) {
        this.login = login;
        this.password = password;
        this.clientId = clientId;
        this.url = url;
        this.secretWord = secretWord;
        this.ligneOperationRepository = ligneOperationRepository;
        this.operationRepository = operationRepository;
        this.jdbc = jdbc;
        this.messageProducer = messageProducer;
        this.middlewareService = middlewareService;

    }

    /**
     * Traite une transaction de manière synchrone et efficace
     */
    public List<ResultMessage> processTransaction(TransactionDTO transDTO) {
        log.debug("Début du traitement de la transaction: {}", transDTO.getTrans().getId());
        List<ResultMessage> result = new ArrayList<>();
        try {
            // 1. Validation de la transaction

            result = processTransactionLogic(transDTO);
            log.debug("Transaction traitée avec succès: {}", transDTO.getTrans().getId());

        } catch (Exception e) {
            log.error("Erreur lors du traitement de la transaction: {}", transDTO.getTrans().getId(), e);
            result.add(createErrorResult(e.getMessage()));
        }

        return result;
    }

    private ResultMessage createErrorResult(String errorMessage) {
        ResultMessage errorResult = new ResultMessage();
        errorResult.setErrCode(-1);
        errorResult.setMsg(errorMessage);
        errorResult.setNumCouche("3");
        return errorResult;
    }

    private List<ResultMessage> processTransactionLogic(TransactionDTO transDTO) throws IOException {

    final List<ResultMessage> reponse = new ArrayList<ResultMessage>();
    if (transDTO == null || transDTO.getTrans() == null) {
        reponse.add(createErrorResult("TransactionDTO ou transaction null"));
        return reponse;
    }

    final Long trnId = transDTO.getTrans().getId();
    final String terminal = transDTO.getTrans().getTerminal();
    final Set<LigneTransaction> listLg = transDTO.getTrans().getLigneTransaction();

    // ⚠️ En prod: supprime les System.out.println
    // System.out.println(...);

    // Tri Java 8 safe
    final List<LigneTransaction> sortedDataLigne = listLg.stream()
            .sorted(Comparator.comparingInt(LigneTransaction::getOrdre))
            .collect(Collectors.toList());

    // Les trois colonnes utiles seulement : charger la ligne avec son opération
    // joignait l'utilisateur et réécrivait toute l'opération à chaque flush.
    final boolean memoire = trnId == null;
    final Map<Long, LigneEtat> lgOperByLigneId = new HashMap<Long, LigneEtat>();
    if (!memoire) {
        jdbc.query("select id, codereponse, reponse, exec from ligne_operation where operation_id = ?",
                rs -> {
                    LigneEtat etat = new LigneEtat(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4));
                    lgOperByLigneId.put(etat.id, etat);
                }, trnId);
    }

    // -------------------------
    // PHASE 2 : APPELS RESEAU (hors TX)
    // -------------------------
    boolean error = false;
    boolean allOkForRevers = true;

    final List<LigneEtat> toSave = new ArrayList<LigneEtat>(sortedDataLigne.size());

    for (LigneTransaction lg : sortedDataLigne) {
        if (error) break;

        final long startLine = System.currentTimeMillis();

        Long ligneId = ligneOperationId(lg.getIdligne());
        LigneEtat lgOper = memoire ? new LigneEtat(0L, null, null, 0) : (ligneId == null ? null : lgOperByLigneId.get(ligneId));
        if (!memoire && lgOper == null && ligneId != null) {
            lgOper = lireLigne(ligneId, trnId);
        }

        ResultMessage msgRet;

        if (lgOper == null) {
            msgRet = createErrorResult("Ligne opération introuvable");
            reponse.add(msgRet);
            error = true;
            continue;
        }

        try {
            LigneTransactionDTO ligneDto = new LigneTransactionDTO(reponse, lg, trnId, terminal);

            if (PrioriteExec.IMMEDIAT.equals(lg.getPriorite())) {

                if (lg.getZeroExiste() == 0 && lg.getParametreService() != null && !lg.getParametreService().isEmpty()) {
                    msgRet = middlewareService.execute(ligneDto);
                } else {
                    msgRet = middlewareService.dummy(ligneDto);
                }

                applyResultToLigneOper(lgOper, msgRet);

                lgOper.setExecute(1);

            } else {
                msgRet = middlewareService.dummy(ligneDto);

                lgOper.setExecute(0);
                if (msgRet == null) {
                    msgRet = createErrorResult("Réponse dummy null");
                    lgOper.setCodereponse("-1");
                    lgOper.setReponse(msgRet.getMsg());
                }
            }

        } catch (Exception ex) {
            msgRet = createErrorResult(ex.getMessage());
            lgOper.setCodereponse(String.valueOf(msgRet.getErrCode()));
            lgOper.setReponse(msgRet.getMsg());
            error = true;
        }

        reponse.add(msgRet);

        boolean ok = (lgOper.getCodereponse() != null && "0".equals(lgOper.getCodereponse()));
        allOkForRevers = allOkForRevers && ok;
        if (!ok) error = true;

        toSave.add(lgOper);

        long durationMs = System.currentTimeMillis() - startLine;
        log.debug("Txn[{}] - Ligne {} traitée en {} ms (execute={}, code={})",
                trnId, lg.getIdligne(), durationMs, lgOper.getExecute(), lgOper.getCodereponse());
    }

    // -------------------------
    // PHASE 3 : WRITE DB (court)
    // -------------------------
    final boolean finalAllOkForRevers = allOkForRevers;
    if (memoire) {
        return reponse;
    }
    txTemplate.execute(status -> {
        for (LigneEtat etat : toSave) {
            jdbc.update("update ligne_operation set codereponse = ?, reponse = ?, exec = ? where id = ?",
                    etat.codereponse, etat.reponse, etat.execute, etat.id);
        }

        if (transDTO.getTrans().getTypeTransaction() != null
                && TypeTransaction.REVERS.equals(transDTO.getTrans().getTypeTransaction())
                && finalAllOkForRevers) {

            Oper oper = operationRepository.findOne(trnId);
            if (oper != null) {
                oper.setCodeMsg("0");
                oper.setAck(1);
                oper.setReponse("REVERSION - " + oper.getReponse());
                operationRepository.saveAndFlush(oper);
            }
        }
        return null;
    });

    return reponse;
}

private Long ligneOperationId(String idligne) {
    if (idligne == null) {
        return null;
    }
    try {
        return Long.valueOf(idligne);
    } catch (NumberFormatException ex) {
        log.warn("idligne illisible: {}", idligne);
        return null;
    }
}

private LigneEtat lireLigne(long ligneId, long operationId) {
    List<LigneEtat> lignes = jdbc.query(
            "select id, codereponse, reponse, exec from ligne_operation where id = ? and operation_id = ?",
            (rs, row) -> new LigneEtat(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4)),
            ligneId, operationId);
    return lignes.isEmpty() ? null : lignes.get(0);
}

private void applyResultToLigneOper(LigneEtat lgOper, ResultMessage msgRet) throws IOException {
    if (msgRet == null) {
        lgOper.setCodereponse("-1");
        lgOper.setReponse("ERREUR: msgRet null");
        return;
    }

    if (msgRet.getErrCode() != 0) {
        lgOper.setCodereponse(String.valueOf(msgRet.getErrCode()));
        lgOper.setReponse(msgRet.getMsg());
        return;
    }

    MessageRetour msgRetour = PartnerHttpClient.convert(msgRet.getResponseEntity(), MessageRetour.class);
    if (msgRetour == null || msgRetour.getCodeErr() == null) {
        lgOper.setCodereponse("-1");
        lgOper.setReponse("Erreur (MessageRetour null)");
        return;
    }

    lgOper.setCodereponse(msgRetour.getCodeErr());
    lgOper.setReponse(msgRetour.getMsg());
}
    /**
     * Validation de la transaction
     */
    /**
     * Logique métier de traitement
     */
    
    /**
     * Envoi vers Kafka (asynchrone)
     */
    private static final class LigneEtat {
        private final long id;
        private String codereponse;
        private String reponse;
        private int execute;

        private LigneEtat(long id, String codereponse, String reponse, int execute) {
            this.id = id;
            this.codereponse = codereponse;
            this.reponse = reponse;
            this.execute = execute;
        }

        private String getCodereponse() {
            return codereponse;
        }

        private void setCodereponse(String codereponse) {
            this.codereponse = codereponse;
        }

        private String getReponse() {
            return reponse;
        }

        private void setReponse(String reponse) {
            this.reponse = reponse;
        }

        private int getExecute() {
            return execute;
        }

        private void setExecute(int execute) {
            this.execute = execute;
        }
    }
}

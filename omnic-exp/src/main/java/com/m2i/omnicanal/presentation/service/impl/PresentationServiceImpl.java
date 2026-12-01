package com.m2i.omnicanal.presentation.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.m2i.omnicanal.model.CasExecution;
import com.m2i.omnicanal.model.FournisseurService;
import com.m2i.omnicanal.model.LigneSchemaEcriture;
import com.m2i.omnicanal.model.LigneTransaction;
import com.m2i.omnicanal.model.Operation;
import com.m2i.omnicanal.model.Parametre;
import com.m2i.omnicanal.model.ParametreSchema;
import com.m2i.omnicanal.model.ParametreUtilisateur;
import com.m2i.omnicanal.model.enumeration.ParamatreType;
import com.m2i.omnicanal.model.enumeration.PrioriteExec;
import com.m2i.omnicanal.model.SchemaEcriture;
import com.m2i.omnicanal.model.Transaction;
import com.m2i.omnicanal.model.TypeService;
import com.m2i.omnicanal.model.util.JsonLigneTransaction;
import com.m2i.omnicanal.model.util.JsonTransaction;

import com.m2i.omnicanal.outils.restclient.model.ResultMessage;
import com.m2i.omnicanal.presentation.domain.AgenceFse;

import com.m2i.omnicanal.presentation.domain.ExternalInfos;
import com.m2i.omnicanal.presentation.domain.FournisseurFSE;
import com.m2i.omnicanal.presentation.domain.LigneOper;
import com.m2i.omnicanal.presentation.domain.Oper;

import com.m2i.omnicanal.presentation.service.AgenceService;
import com.m2i.omnicanal.presentation.service.FournisseurServiceService;
import com.m2i.omnicanal.presentation.service.LigneOperationService;
import com.m2i.omnicanal.presentation.service.LigneSchemaEcritureService;
import com.m2i.omnicanal.presentation.service.OperationService;
import com.m2i.omnicanal.presentation.service.PresentationDetailService;
import com.m2i.omnicanal.presentation.service.PresentationService;
import com.m2i.omnicanal.presentation.service.SchemaEcritureService;
import com.m2i.omnicanal.presentation.service.SchemaMotif;
import com.m2i.omnicanal.presentation.service.UserService;
import com.m2i.omnicanal.presentation.domain.SchemaEcrit;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import com.m2i.omnicanal.presentation.service.util.Util;
import jakarta.inject.Inject;
import com.m2i.omnicanal.presentation.service.HazelcastConfigCacheService;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.json.simple.JSONObject;

import javax.xml.bind.JAXBException;

import org.slf4j.LoggerFactory;

/**
 *
 * @author cda
 */
@org.springframework.stereotype.Service
public class PresentationServiceImpl implements PresentationService {

    @Inject
    PresentationDetailService presentationDetailService;
    @Inject
    SchemaEcritureService schemaEcritureService;
    @Inject
    FournisseurServiceService fournisseurServiceService;
    @Inject
    OperationService operationService;
    @Inject
    UserService userService;
    @Inject
    AgenceService agenceService;
    @Inject
    LigneOperationService lgOperationService;
    @Inject
    LigneSchemaEcritureService ligneSchemaEcritureService;
    @Inject
    JdbcTemplate jdbc;
    private TransactionTemplate lectures;
    private final ExecutorService journal = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2048),
            tache -> {
                Thread fil = new Thread(tache, "trace-operation");
                fil.setDaemon(true);
                return fil;
            },
            new ThreadPoolExecutor.DiscardPolicy());
    private final ConcurrentHashMap<String, TraceMemoire> traces = new ConcurrentHashMap<>();
    private final org.slf4j.Logger log = LoggerFactory.getLogger(PresentationServiceImpl.class);
    @Inject
    HazelcastConfigCacheService hazelcastConfigCacheService;
    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Lecture<List<SchemaEcriture>>> schemas = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Lecture<FournisseurFSE>> fournisseurs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Lecture<AgenceFse>> agences = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Plan> plans = new ConcurrentHashMap<>();
    private static final long LECTURE_MS = 60_000L;

    @Inject
    void reglageLectures(PlatformTransactionManager manager) {
        TransactionTemplate modele = new TransactionTemplate(manager);
        modele.setReadOnly(true);
        this.lectures = modele;
    }

    private List<SchemaEcriture> getlistShEcriture(TypeService typeService) {
        String cle = typeService.getCodeTypeService();
        long maintenant = System.currentTimeMillis();
        Lecture<List<SchemaEcriture>> connue = schemas.get(cle);
        if (connue != null && connue.echeance > maintenant) {
            return connue.valeur;
        }
        List<SchemaEcriture> charges = lectures.execute(status -> chargerSchemas(typeService));
        schemas.put(cle, new Lecture<>(charges, maintenant + LECTURE_MS));
        return charges;
    }

    private List<SchemaEcriture> chargerSchemas(TypeService typeService) {
        List<SchemaEcriture> charges = schemaEcritureService.findByService(typeService);
        if (charges != null) {
            for (SchemaEcriture schema : charges) {
                if (schema instanceof SchemaEcrit ecrit) {
                    ecrit.getPatternCode();
                }
                if (schema.getConstitues() == null) {
                    continue;
                }
                for (LigneSchemaEcriture ligne : schema.getConstitues()) {
                    ligne.getId();
                    ligne.getOrdre();
                    ligne.getPriorite();
                    ligne.isCanDuplicate();
                    ligne.getApiUtil();
                    ligne.getTypeMethode();
                    ligne.getAgenceImput();
                    if (ligne.getSchemaEcriture() != null && ligne.getSchemaEcriture().getTypeService() != null) {
                        ligne.getSchemaEcriture().getTypeService().getCodeTypeService();
                    }
                    if (ligne.getInscrits() == null) {
                        continue;
                    }
                    for (ParametreSchema parametre : ligne.getInscrits()) {
                        parametre.getCodeParametre();
                        parametre.getValeur();
                        parametre.getCodeParametreFonction();
                    }
                }
            }
        }
        return charges;
    }

    private FournisseurFSE fseDe(String code) {
        if (code == null) {
            return null;
        }
        long maintenant = System.currentTimeMillis();
        Lecture<FournisseurFSE> connue = fournisseurs.get(code);
        if (connue != null && connue.echeance > maintenant) {
            return connue.valeur;
        }
        FournisseurFSE charge = lectures.execute(status -> {
            FournisseurFSE ligne = fournisseurServiceService.findUoByCodeFse(code);
            if (ligne != null) {
                ligne.getId();
                ligne.getCodeFse();
                ligne.getStatut();
                if (ligne.getPays() != null) {
                    ligne.getPays().getId();
                }
            }
            return ligne;
        });
        if (charge != null) {
            fournisseurs.put(code, new Lecture<>(charge, maintenant + LECTURE_MS));
        }
        return charge;
    }

    private AgenceFse agenceDe(String codeAgence, FournisseurFSE fse) {
        if (codeAgence == null || fse == null || fse.getId() == null) {
            return null;
        }
        String cle = codeAgence + "|" + fse.getId();
        long maintenant = System.currentTimeMillis();
        Lecture<AgenceFse> connue = agences.get(cle);
        if (connue != null && connue.echeance > maintenant) {
            return connue.valeur;
        }
        AgenceFse charge = lectures.execute(status -> {
            AgenceFse ligne = rechercheAgence(codeAgence, fse);
            if (ligne != null) {
                ligne.getId();
                ligne.getCodeAgence();
            }
            return ligne;
        });
        if (charge != null) {
            agences.put(cle, new Lecture<>(charge, maintenant + LECTURE_MS));
        }
        return charge;
    }

    private record Lecture<T>(T valeur, long echeance) {
    }

    private Map<String, String> indexParams(List<ParametreUtilisateur> params) {
        Map<String, String> map = new HashMap<>(params.size() * 2);
        for (ParametreUtilisateur p : params) {
            map.put(p.getCodeParametre(), p.getValeur());
        }
        return map;
    }

    @Override
    public Transaction findTransaction(String codeUo, TypeService typeService, List<ParametreUtilisateur> listparamUser, String reference, String canal) {
        log.debug("RECHERCHE DE LA LIGNE DE TRANSACTION");
        Transaction trans = new Transaction();

        try {
            if (typeService != null) {
                Map<String, String> pidx = indexParams(listparamUser);
                String codeOperationEx = (reference != null) ? reference : pidx.get("REFERENCE");
                String clePlan = clePlan(typeService, pidx, codeUo);
                Plan plan = plans.get(clePlan);
                if (plan != null && plan.echeance > System.currentTimeMillis()) {
                    Transaction rapide = instancier(plan, pidx, codeOperationEx, canal, typeService);
                    if (rapide != null) {
                        return rapide;
                    }
                }
                List<SchemaEcriture> listShEcriture = getlistShEcriture(typeService); //schemaEcritureService.findByService(typeService);
                Set<LigneSchemaEcriture> listLigneShEcriture = new LinkedHashSet<>();
                boolean bool = false;
                FournisseurFSE fseSource = new FournisseurFSE();
                FournisseurFSE fseDest = new FournisseurFSE();
                fseSource = fseDe(pidx.get("CODEFSESOURCE"));
                fseDest = fseDe(pidx.get("CODEFSEDEST"));

                CasExecution cas = "NORMAL".equals(pidx.get("CAS")) ? CasExecution.NORMAL : CasExecution.REVERSION;
                String cdeAgenceSource = pidx.get("CODEAGENCESOURCE");
                String cdeAgenceDest = pidx.get("CODEAGENCEDEST");
                AgenceFse agenceFseSource = agenceDe(cdeAgenceSource, fseSource);
                AgenceFse agenceFseDest = agenceDe(cdeAgenceDest, fseDest);
                String lockKey = typeService.getCodeTypeService() + "|" + codeOperationEx;
                ReentrantLock lock = locks.computeIfAbsent(lockKey, k -> new ReentrantLock());
                lock.lock();
                try {
                    
                for (SchemaEcriture schemaEcriture : listShEcriture) {
                    if (bool) {
                        break;
                    }
                    if (cdeAgenceSource != null && cdeAgenceDest != null) {
                        bool = rechercheSchema(fseSource, fseDest, schemaEcriture, cdeAgenceSource, cdeAgenceDest);
                    } else {
                        bool = rechercheSchema(fseSource, fseDest, schemaEcriture);
                    }
                    if (bool == true) {
                        Set<LigneSchemaEcriture> listLigneShEcritureCopy = new LinkedHashSet<>(schemaEcriture.getConstitues());
                        listLigneShEcriture = trierLigneSchema(listLigneShEcritureCopy);

                    }
                }
                if (bool == true) {
                    trans.setFse(null);
                    trans.setService(null);
                    trans.setTerminal(canal);
                    trans.setReferenceEx(codeOperationEx);

                    Set<LigneTransaction> lignesConstruites = getLigneTransaction(agenceFseSource, agenceFseDest, codeUo, fseSource, fseDest, listparamUser, new LinkedHashSet<>(listLigneShEcriture), cas);
                    ZonedDateTime maintenant = ZonedDateTime.now();
                    String codeOperation = UUID.randomUUID().toString().toUpperCase();
                    int rang = 1;
                    for (LigneTransaction lg : lignesConstruites) {
                        lg.setIdligne(Integer.toString(rang++));
                    }
                    trans.setId(null);
                    trans.setLigneTransaction(new LinkedHashSet<>(lignesConstruites));
                    traces.put(codeOperationEx, new TraceMemoire(codeOperation, java.sql.Timestamp.from(maintenant.toInstant()),
                            codeOperationEx, fseSource.getCodeFse(), fseDest.getCodeFse(), canal,
                            typeService.getId(), maintenant));
                    memoriser(clePlan, trans, pidx);

                    log.debug("RECHERCHE AVEC SUCCES DE LA LIGNE DE TRANSACTION");
                } else {
                    trans = null;
                }
                } catch (Exception e) {
                    log.error("findTransaction failed: {}", e.getMessage(), e);
                    throw e; // ✅ rollback transaction
                } finally {
                    try {
                        lock.unlock();
                    } finally {
                        if (!lock.hasQueuedThreads()) {
                            locks.remove(lockKey, lock);
                        }
                    }
                }

            } else {
                trans = null;
            }
            log.debug("FIN RECHERCHE DE LA LIGNE DE TRANSACTION");
        } catch (Exception e) {
            System.out.println("Error" + e);
        }
        return trans;
    }

    private Set<LigneSchemaEcriture> trierLigneSchema(Set<LigneSchemaEcriture> ligneSchema) {
        Set<LigneSchemaEcriture> ligneSch = ligneSchema.stream().sorted((x1, x2) -> (int) (x1.getOrdre() - x2.getOrdre())).collect(Collectors.toSet());
        return ligneSch;
    }

    public Set<LigneSchemaEcriture> findSchema(TypeService typeService, FournisseurService fseSource, FournisseurService fseDest) {
        boolean bool = false;
        List<SchemaEcriture> listShEcriture = getlistShEcriture(typeService);// schemaEcritureService.findByService(typeService);
        Set<LigneSchemaEcriture> listLigneShEcriture = new LinkedHashSet<>();
        Iterator it = listShEcriture.iterator();
        SchemaEcriture schemaEcriture = new SchemaEcriture();
        if (fseSource != null && fseDest != null) {
            while (it.hasNext() && bool == false) {
                schemaEcriture = (SchemaEcriture) it.next();
                bool = rechercheSchema(fseSource, fseDest, schemaEcriture);
                if (bool == true) {
                    listLigneShEcriture = schemaEcriture.getConstitues();
                }
            }
            LigneSchemaEcriture lgschemaEcriture = new LigneSchemaEcriture();
            /*
         while(it.hasNext() ) {
              lgschemaEcriture=(LigneSchemaEcriture) it.next();
                  lgschemaEcriture.getInscrits()
         }*/
        }
        if (listLigneShEcriture.isEmpty()) {
            return null;
        } else {
            return listLigneShEcriture;
        }
    }

    private boolean rechercheSchema(FournisseurService fseSource, FournisseurService fseDest, SchemaEcriture shEcriture) {
        return rechercheSchema(fseSource, fseDest, shEcriture, null, null);
    }

    private boolean rechercheSchema(FournisseurService fseSource, FournisseurService fseDest, SchemaEcriture shEcriture, String codeAgenceSource, String codeAgenceDest) {
        if (!(shEcriture instanceof SchemaEcrit schema)) {
            return false;
        }
        String motif = schema.getPatternCode();
        if (motif == null || motif.isBlank()) {
            log.warn("Schema {} sans motif", shEcriture.getId());
            return false;
        }
        boolean sameFse = Objects.equals(fseSource.getCodeFse(), fseDest.getCodeFse());
        boolean samePays = memePays(fseSource, fseDest);
        int siege = codeAgenceSource != null && codeAgenceSource.equals(codeAgenceDest) ? 1 : 0;
        boolean bothBanque = "BANQUE".equals(fseSource.getStatut()) && "BANQUE".equals(fseDest.getStatut());
        return SchemaMotif.correspond(motif, sameFse, samePays, siege, bothBanque, fseSource.getCodeFse(), fseDest.getCodeFse());
    }

    private boolean memePays(FournisseurService source, FournisseurService dest) {
        if (source.getPays() == null || dest.getPays() == null) {
            return false;
        }
        return Objects.equals(source.getPays().getId(), dest.getPays().getId());
    }

    private AgenceFse rechercheAgence(String codeAgence, FournisseurFSE fse) {
        return agenceService.findByCodeAgenceAndFournisseurServiceId(codeAgence, fse.getId());
    }

    private String rechercheValeurDansTableau(List<ParametreUtilisateur> listeParametre, String param) {

        for (ParametreUtilisateur elementParam : listeParametre) {
            if (elementParam.getCodeParametre().equals(param)) {
                return elementParam.getValeur();
            }
        }
        return null;
    }



    private Set<LigneTransaction> getLigneTransaction(AgenceFse agenceSource, AgenceFse agenceDest, String codeUo, FournisseurFSE fseSource, FournisseurFSE fseDest, List<ParametreUtilisateur> listparamUser, Set<LigneSchemaEcriture> listLigneShEcriture, CasExecution cas) throws Exception {
        Set<LigneTransaction> ligneTransaction = new HashSet<LigneTransaction>();
        ligneTransaction = presentationDetailService.getTransactionInterne(agenceSource, agenceDest, codeUo, fseSource, fseDest, listparamUser, listLigneShEcriture, cas);
        //   Set<LigneTransaction> ligneTrans = trierLigneTransaction(ligneTransaction);

        return ligneTransaction;
    }

    @Override
    public ResultMessage findByNumeroCouche(List<ResultMessage> rMsg, String numeroCouche) {
        Iterator it = rMsg.iterator();
        ResultMessage elementMsg = new ResultMessage();
        ResultMessage resultMessage = new ResultMessage();
        while (it.hasNext()) {
            elementMsg = (ResultMessage) it.next();
            if (elementMsg.getNumCouche().equals(numeroCouche)) {
                resultMessage.setErrCode(elementMsg.getErrCode());
                resultMessage.setMsg(elementMsg.getMsg());
                resultMessage.setNumCouche(elementMsg.getNumCouche());
                return resultMessage;
            }
        }
        return resultMessage;
    }

    @Override
    public List<ResultMessage> findResponseEntity(List<ResultMessage> rMsg, String numeroCouche) {
        Iterator it = rMsg.iterator();
        ObjectMapper mapper = new ObjectMapper();
        List<ResultMessage> res = null;
        ResultMessage resultMessage = new ResultMessage();
        while (it.hasNext()) {
            resultMessage = (ResultMessage) it.next();
            if (resultMessage.getNumCouche().equals(numeroCouche) && resultMessage.getResponseEntity() != null) {
                res = (List<ResultMessage>) resultMessage.getResponseEntity();
            }
        }
        return res;
    }

    @Override
    public JSONObject findResponseJson(List<ResultMessage> rMsg, String numeroCouche) {
        JSONObject json = new JSONObject();
        try {
            json.put("reponse", rMsg);
        } catch (Exception ex) {
            Logger.getLogger(PresentationServiceImpl.class.getName()).log(Level.SEVERE, null, ex);
        }
        return json;
    }

    @Override
    public JSONObject getJsonObject(String numCouche, int errCode, String msg, String responseType, Object responseEntity) {
        JSONObject object = new JSONObject();
        object.put("numCouche", numCouche);
        object.put("msg", msg);
        object.put("responseType", responseType);
        object.put("errCode", errCode);
        object.put("responseEntity", responseEntity);
        return object;

    }

    @Override
    public ResultMessage getResultMessage(String numCouche, int errCode, String msg, String responseType, Object responseEntity) {
        ResultMessage object = new ResultMessage();
        object.setErrCode(errCode);
        object.setMsg(msg);
        object.setNumCouche(numCouche);
        object.setResponseEntity(responseEntity);
        object.setResponseType(responseType);

        return object;

    }

    // imports utiles
// import com.google.gson.JsonElement;
// import com.google.gson.JsonArray;
// import com.google.gson.JsonObject;
// import java.util.List;
    public boolean rechercheSucess(JsonElement jsonElement, List<String> list) {
        if (jsonElement == null || jsonElement.isJsonNull()) {
            return false;
        }

        if (jsonElement.isJsonArray()) {
            JsonArray arr = jsonElement.getAsJsonArray();
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject obj = el.getAsJsonObject();
                long code = obj.has("errCode") && obj.get("errCode").isJsonPrimitive()
                        ? obj.get("errCode").getAsLong()
                        : -1L; // considère comme erreur si absent
                if (code != 0) {
                    list.add(obj.toString());
                } else {
                    return true;
                }
            }
        } else if (jsonElement.isJsonObject()) {
            JsonObject root = jsonElement.getAsJsonObject();
            JsonElement rep = root.get("reponse");
            if (rep != null && rep.isJsonArray()) {
                JsonArray arr = rep.getAsJsonArray();
                for (JsonElement el : arr) {
                    if (!el.isJsonObject()) {
                        continue;
                    }
                    JsonObject obj = el.getAsJsonObject();
                    long code = obj.has("errCode") && obj.get("errCode").isJsonPrimitive()
                            ? obj.get("errCode").getAsLong()
                            : -1L;
                    if (code != 0) {
                        list.add(obj.toString());
                    } else {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean recherche(String key, JsonElement jsonElement) {
        if (jsonElement == null || jsonElement.isJsonNull() || key == null) {
            return false;
        }

        if (jsonElement.isJsonArray()) {
            JsonArray arr = jsonElement.getAsJsonArray();
            for (JsonElement el : arr) {
                if (el.isJsonObject() && el.getAsJsonObject().has(key)) {
                    return true;
                }
            }
        } else if (jsonElement.isJsonObject()) {
            return jsonElement.getAsJsonObject().has(key);
        }
        return false;
    }

    /**
     *
     * @param key
     * @param jsonElement
     * @param list
     * @return
     * @throws ParseException
     */
    @Override

    public List<String> check(String key, JsonElement jsonElement, List<String> list) {
        String key2 = "responseEntity";
        if (jsonElement.isJsonArray()) {
            for (JsonElement jsonElement1 : jsonElement.getAsJsonArray()) {
                check(key, jsonElement1, list);
            }
        } else if (jsonElement.isJsonObject()) {
            Set<Map.Entry<String, JsonElement>> entrySet = jsonElement
                    .getAsJsonObject().entrySet();

            for (Map.Entry<String, JsonElement> entry : entrySet) {
                String key1 = entry.getKey();
                if (key1.equals(key)) {

                    if (!"null".equals(entry.getValue().toString())) {
                        try {
                            if (recherche(key2, entry.getValue())) {

                                list.add(entry.getValue().toString());
                            }
                        } catch (Exception e) {

                        }
                    }
                }

                //JSONObject jsonObject = (JSONObject) obj;
                check(key, entry.getValue(), list);

            }

        } else if (jsonElement.toString().equals(key)) {
            list.add(jsonElement.toString());
        }
        return list;
    }

    @Override
    public Object setJsonResponseEntity(List<ResultMessage> rMsg) {
        throw new UnsupportedOperationException("Not supported yet."); //To change body of generated methods, choose Tools | Templates.
    }

    public OperationService.ResumeOperation resume(String reference) {
        TraceMemoire trace = reference == null ? null : traces.get(reference);
        if (trace == null) {
            return new OperationService.ResumeOperation(null, null, reference);
        }
        return new OperationService.ResumeOperation(trace.codeOperation, trace.date, trace.reference);
    }

    public void cloturerApres(Long id, String reference, String message, String code, ExternalInfos external) {
        if (id == null) {
            archiver(reference, message, code, external);
            return;
        }
        journal.execute(() -> {
            try {
                operationService.cloturer(id, message, code, xml(external));
            } catch (RuntimeException ex) {
                log.debug("clôture non écrite {}", id);
            }
        });
    }

    public void archiver(String reference, String message, String code, ExternalInfos external) {
        TraceMemoire trace = reference == null ? null : traces.remove(reference);
        if (trace == null) {
            return;
        }
        String reponse = couper(message);
        String codeMsg = couper(code);
        journal.execute(() -> {
            try {
                jdbc.update(
                        "insert into operation (extype, ack, code_operation, date_operation, fse_code_dest, fse_code_source, reference, reponse, codemsg, terminal, external_infos, type_service_id) values ('Oper', 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        trace.codeOperation, trace.quand, trace.fseDest, trace.fseSource, trace.reference, reponse, codeMsg, trace.terminal, xml(external), trace.typeServiceId);
            } catch (RuntimeException ex) {
                log.debug("trace opération non écrite {}", trace.reference);
            }
        });
    }

    private static String xml(ExternalInfos external) {
        if (external == null) {
            return null;
        }
        try {
            return Util.marshall(external, String.class);
        } catch (JAXBException ex) {
            return null;
        }
    }

    private static String couper(String valeur) {
        if (valeur == null || valeur.length() <= 255) {
            return valeur;
        }
        return valeur.substring(0, 255);
    }

    private record TraceMemoire(String codeOperation, java.sql.Timestamp quand, String reference, String fseSource,
            String fseDest, String terminal, Long typeServiceId, ZonedDateTime date) {
    }

    private record ModeleParam(String code, String fonction, String revers, String nom, ParamatreType type,
            String valeur, List<String> sources) {
    }

    private record ModeleLigne(com.m2i.omnicanal.model.Methode methode, PrioriteExec priorite, Integer ordre,
            Long idSchema, List<ModeleParam> params) {
    }

    private record Plan(List<ModeleLigne> lignes, long echeance) {
    }

    private static String clePlan(TypeService typeService, Map<String, String> pidx, String codeUo) {
        return typeService.getCodeTypeService() + "|" + pidx.get("CODEFSESOURCE") + "|" + pidx.get("CODEFSEDEST")
                + "|" + pidx.get("CODEAGENCESOURCE") + "|" + pidx.get("CODEAGENCEDEST") + "|" + pidx.get("CAS")
                + "|" + codeUo;
    }

    private void memoriser(String cle, Transaction trans, Map<String, String> pidx) {
        if (trans.getLigneTransaction() == null || trans.getLigneTransaction().isEmpty()) {
            return;
        }
        List<ModeleLigne> lignes = new ArrayList<>();
        for (LigneTransaction lg : trans.getLigneTransaction()) {
            if (lg.getMethodeApi() == null) {
                return;
            }
            lg.getMethodeApi().getId();
            List<ModeleParam> params = new ArrayList<>();
            if (lg.getParametreService() != null) {
                for (Parametre param : lg.getParametreService()) {
                    params.add(new ModeleParam(param.getCodeParametre(), param.getCodeParametreFonction(),
                            param.getCodeParametreRevers(), param.getNomParametre(), param.getTypeParametre(),
                            param.getValeur(), sources(pidx, param.getValeur())));
                }
            }
            lignes.add(new ModeleLigne(lg.getMethodeApi(), lg.getPriorite(), lg.getOrdre(), lg.getIdSchema(), List.copyOf(params)));
        }
        if (plans.size() > 32) {
            plans.clear();
        }
        plans.put(cle, new Plan(List.copyOf(lignes), System.currentTimeMillis() + LECTURE_MS));
    }

    private Transaction instancier(Plan plan, Map<String, String> pidx, String reference, String canal, TypeService typeService) {
        Transaction trans = new Transaction();
        trans.setTerminal(canal);
        trans.setReferenceEx(reference);
        Set<LigneTransaction> lignes = new LinkedHashSet<>();
        int rang = 1;
        for (ModeleLigne modele : plan.lignes) {
            LigneTransaction lg = new LigneTransaction();
            lg.setMethodeApi(modele.methode);
            lg.setPriorite(modele.priorite);
            lg.setOrdre(modele.ordre);
            lg.setIdSchema(modele.idSchema);
            lg.setIdligne(Integer.toString(rang++));
            Set<Parametre> params = new LinkedHashSet<>();
            for (ModeleParam modeleParam : modele.params) {
                Parametre param = new Parametre();
                param.setCodeParametre(modeleParam.code);
                param.setCodeParametreFonction(modeleParam.fonction);
                param.setCodeParametreRevers(modeleParam.revers);
                param.setNomParametre(modeleParam.nom);
                param.setTypeParametre(modeleParam.type);
                String valeur = valeurLiee(pidx, modeleParam);
                if (valeur == null) {
                    return null;
                }
                param.setValeur(valeur);
                params.add(param);
            }
            lg.setParametreService(params);
            lg.setZeroExiste(montantNul(params) ? 1 : 0);
            lignes.add(lg);
        }
        trans.setId(null);
        trans.setLigneTransaction(lignes);
        ZonedDateTime maintenant = ZonedDateTime.now();
        String codeOperation = UUID.randomUUID().toString().toUpperCase();
        traces.put(reference, new TraceMemoire(codeOperation, java.sql.Timestamp.from(maintenant.toInstant()),
                reference, pidx.get("CODEFSESOURCE"), pidx.get("CODEFSEDEST"), canal, typeService.getId(), maintenant));
        return trans;
    }

    private static List<String> sources(Map<String, String> pidx, String valeur) {
        if (valeur == null || valeur.isEmpty()) {
            return List.of();
        }
        List<String> codes = new ArrayList<>();
        for (Map.Entry<String, String> entree : pidx.entrySet()) {
            if (valeur.equals(entree.getValue())) {
                codes.add(entree.getKey());
            }
        }
        return List.copyOf(codes);
    }

    /** Valeur fixe, ou la valeur actuelle des champs de la requête qui l'ont fournie. */
    private static String valeurLiee(Map<String, String> pidx, ModeleParam modele) {
        if (modele.sources.isEmpty()) {
            return modele.valeur;
        }
        String retenue = null;
        for (String code : modele.sources) {
            if (!pidx.containsKey(code)) {
                return null;
            }
            String actuelle = pidx.get(code);
            if (retenue == null) {
                retenue = actuelle;
            } else if (!retenue.equals(actuelle)) {
                return null;
            }
        }
        return retenue;
    }

    private static boolean montantNul(Set<Parametre> params) {
        for (Parametre param : params) {
            if (!"MONTANT".equals(param.getCodeParametreFonction()) || param.getValeur() == null) {
                continue;
            }
            String valeur = param.getValeur().isEmpty() ? "0" : param.getValeur();
            try {
                if (Double.parseDouble(valeur) == 0D) {
                    return true;
                }
            } catch (NumberFormatException ex) {
                return false;
            }
        }
        return false;
    }
}

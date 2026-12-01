package com.m2i.pti.service;

import com.m2i.pti.repository.CompteRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class LedgerAccountAdmission {

    private final Logger log = LoggerFactory.getLogger(LedgerAccountAdmission.class);
    private final CompteRepository comptes;
    private final String url;
    private final String username;
    private final String password;
    private final Set<String> connus = ConcurrentHashMap.newKeySet();

    public LedgerAccountAdmission(
            CompteRepository comptes,
            @Value("${ledger.authority.url:jdbc:postgresql://127.0.0.1:5540/moteur}") String url,
            @Value("${ledger.authority.username:ledger}") String username,
            @Value("${ledger.authority.password:ledger}") String password) {
        this.comptes = comptes;
        this.url = url;
        this.username = username;
        this.password = password;
    }

    public void admit(CompteService.CompteVirement compte) {
        if (compte.codeFse() == null || compte.codeFse().isBlank() || compte.valeurCompte() == null || compte.valeurCompte().isBlank()) {
            throw LedgerTransferException.rejected("compte illisible");
        }
        String id = compte.codeFse() + ":" + compte.valeurCompte();
        if (connus.contains(id)) {
            return;
        }
        long posted = minor(solde(compte.id()));
        boolean client = "CPTECLIENT".equals(compte.etiquette()) || "CPTECLIENTPTI".equals(compte.etiquette());
        try (Connection connection = DriverManager.getConnection(url, username, password);
             PreparedStatement statement = connection.prepareStatement(
                     "insert into ledger.account_authority (account_id, currency, kind, overdraft, overdraft_limit, posted, reserved, source_version, status) values (?, 'XOF', ?, ?, ?, ?, 0, 1, 'LEGACY') on conflict (account_id) do nothing")) {
            statement.setString(1, id);
            statement.setShort(2, (short) (client ? 4 : 1));
            statement.setBoolean(3, posted < 0);
            statement.setLong(4, posted < 0 ? -posted : 0);
            statement.setLong(5, posted);
            statement.executeUpdate();
            connus.add(id);
        } catch (SQLException error) {
            log.warn("autorité injoignable pour {} : {}", id, error.toString());
            throw LedgerTransferException.unknown("décision inconnue, renvoyez la même référence");
        }
    }

    private BigDecimal solde(long id) {
        List<BigDecimal> rows = comptes.findSoldePourMoteur(id);
        if (rows.size() != 1) {
            throw LedgerTransferException.rejected("Compte inexistant");
        }
        return rows.get(0);
    }

    private static long minor(BigDecimal solde) {
        if (solde == null) {
            return 0;
        }
        try {
            return solde.setScale(0, RoundingMode.UNNECESSARY).longValueExact();
        } catch (ArithmeticException error) {
            throw LedgerTransferException.rejected("solde non entier");
        }
    }
}

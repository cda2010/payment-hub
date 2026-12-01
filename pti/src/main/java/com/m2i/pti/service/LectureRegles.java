package com.m2i.pti.service;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Mémorise une lecture de règles (frais, cumuls).
 * Ces règles changent rarement : les relire et les réinterpréter à chaque virement
 * occupait les fils de PTI. Un enregistrement ou une suppression vide le cache,
 * et chaque entrée expire au bout d'une minute.
 */
public final class LectureRegles {

    private static final long DUREE_MS = 60_000L;
    private static final int PLAFOND = 8_192;

    private final ConcurrentHashMap<String, Entree<?>> entrees = new ConcurrentHashMap<>();

    @SuppressWarnings("unchecked")
    <T> List<T> lire(String cle, Supplier<List<T>> chargeur) {
        long maintenant = System.currentTimeMillis();
        Entree<?> deja = entrees.get(cle);
        if (deja != null && deja.echeance > maintenant) {
            return (List<T>) deja.valeur;
        }
        List<T> valeur = figer(chargeur.get());
        if (entrees.size() >= PLAFOND) {
            entrees.clear();
        }
        entrees.put(cle, new Entree<>(valeur, maintenant + DUREE_MS));
        return valeur;
    }

    /** Ne mémorise pas une absence : une personne créée ensuite reste visible. */
    @SuppressWarnings("unchecked")
    public <T> List<T> lireSiTrouve(String cle, Supplier<List<T>> chargeur) {
        long maintenant = System.currentTimeMillis();
        Entree<?> deja = entrees.get(cle);
        if (deja != null && deja.echeance > maintenant) {
            return (List<T>) deja.valeur;
        }
        List<T> valeur = chargeur.get();
        if (valeur == null || valeur.isEmpty()) {
            return List.of();
        }
        memoriser(cle, valeur);
        return List.copyOf(valeur);
    }

    public <T> void memoriser(String cle, List<T> valeur) {
        if (valeur == null || valeur.isEmpty()) {
            return;
        }
        if (entrees.size() >= PLAFOND) {
            entrees.clear();
        }
        entrees.put(cle, new Entree<>(List.copyOf(valeur), System.currentTimeMillis() + DUREE_MS));
    }

    void vider() {
        entrees.clear();
    }

    public static String cle(Object... parties) {
        StringBuilder cle = new StringBuilder();
        for (Object partie : parties) {
            cle.append(partie == null ? "-" : partie.toString()).append('|');
        }
        return cle.toString();
    }

    private static <T> List<T> figer(List<T> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return List.copyOf(source);
    }

    private static final class Entree<T> {
        private final List<T> valeur;
        private final long echeance;

        private Entree(List<T> valeur, long echeance) {
            this.valeur = valeur;
            this.echeance = echeance;
        }
    }
}

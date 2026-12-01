# Exemple à implémenter — Consultation de solde

Produit catalogue `CONSULTATION_SOLDE`, version `1.0`, statut de départ `DRAFT`.

Il ne déplace pas d'argent. Il montre la méthode retenue pour les écrans : un formKey générique sur le produit, et le suffixe du fournisseur choisit l'écran spécialisé seulement si ce formulaire existe.

Les fournisseurs sont déjà en place.

| Code FSE | Nom | Suffixe déjà enregistré |
|---|---|---|
| `0011` | CORIS MONEY CBI BURKINA | `coris-money` |
| `0001` | Orange Money | `orange-money` |

Résultat attendu au runtime :

| Fournisseur choisi | Écran du compte |
|---|---|
| `0011` | `balance-account-coris-money` |
| `0001` | `balance-account` |

Orange Money n'a pas de formulaire `balance-account-orange-money`. Le produit ne déclare pas une ligne par fournisseur.

---

## Étape 1 — Processus BPMN

Fichier : `payment-channel-api/src/main/resources/modules/payment-admin-module/processes/balance-inquiry.bpmn20.xml`

Processus `balanceInquiry`, nom « Consultation de solde ».

```text
start
  → SELECT_ACCOUNT          userTask, formKey balance-account
  → GET_BALANCE             serviceTask, capability GET_BALANCE, rôle SOURCE
  → SHOW_BALANCE            userTask, formKey balance-result
  → end
```

`GET_BALANCE` utilise le délégué catalogue et l'opération par défaut de la capability (`GET_BALANCE`).

```xml
<serviceTask id="GET_BALANCE" name="Consulter le solde"
             flowable:delegateExpression="${catalogStepDelegate}"
             pay:capability="GET_BALANCE"
             pay:actorRole="SOURCE" />
```

Les `activityId` sont exactement `SELECT_ACCOUNT`, `GET_BALANCE` et `SHOW_BALANCE`.

## Étape 2 — Formulaires

Trois fichiers dans `payment-channel-api/src/main/resources/modules/payment-admin-module/forms/`.

| Fichier | Rôle |
|---|---|
| `balance-account.json` | Écran commun. Champ `account` (compte à consulter) et champ `phone`. |
| `balance-account-coris-money.json` | Même saisie, plus le champ `alias` propre à Coris Money. |
| `balance-result.json` | Lecture seule : `account`, `postedBalance`, `currency`. |

Pas de fichier `balance-account-orange-money.json`. C'est le cas qui doit retomber sur l'écran commun.

## Étape 3 — Produit

Écran Catalogue de services, **Nouveau produit**.

| Champ | Valeur |
|---|---|
| Code | `CONSULTATION_SOLDE` |
| Nom | Consultation de solde |
| Catégorie | celle des services de compte déjà utilisée par le catalogue |
| Description | Consulte le solde d'un compte wallet sans mouvement. |
| Statut | `DRAFT` |
| Version initiale | `1.0` |
| Process RapidBPMN | `balanceInquiry` |
| Type de service | `CONSULTATION_SOLDE` |
| Steps | `SELECT_ACCOUNT`, `GET_BALANCE`, `SHOW_BALANCE` |

## Étape 4 — Rôle

Un seul rôle.

| Code | Libellé | Cardinalité | Sélection |
|---|---|---|---|
| `SOURCE` | Compte consulté | `ONE_REQUIRED` | `USER` |

## Étape 5 — Participants

| Rôle | Fournisseur | Défaut |
|---|---|---|
| `SOURCE` | `0011` | oui |
| `SOURCE` | `0001` | non |

Les codes sont les codes FSE. Le suffixe est lu sur la fiche du fournisseur, pas recopié ici.

## Étape 6 — Bindings

Trois lignes. Aucune ne porte de provider.

| Step | Kind | Rôle | Source | formKey ou capability |
|---|---|---|---|---|
| `SELECT_ACCOUNT` | `UI` | `SOURCE` | `FORM_KEY` | `balance-account` |
| `GET_BALANCE` | `CAPABILITY` | `SOURCE` | — | `GET_BALANCE` |
| `SHOW_BALANCE` | `UI` | `SOURCE` | `FORM_KEY` | `balance-result` |

`SELECT_ACCOUNT` ne se répète pas pour Coris Money ni pour Orange Money.

## Étape 7 — Journey

| Champ | Valeur |
|---|---|
| Code journey | `CONSULTATION_SOLDE` |
| Canaux | `WEB`, `MOBILE` |
| Canal par défaut | `MOBILE` |
| Audiences | `CLIENT` |
| Audience par défaut | `CLIENT` |

## Étape 8 — Présentation

Une section de base, sans overlay de canal.

| Champ | Valeur |
|---|---|
| id | `balance` |
| Affichage | détail |
| Source | contexte du paiement |
| Titre | Solde |
| Champs | `account`, `postedBalance`, `currency` |

## Étape 9 — Ce qui reste vide

- Approbation : désactivée. Une consultation n'a pas de maker/checker.
- Historique et messages : les textes par défaut du catalogue.
- Pas de frais, pas de plafond, pas de commission.

## Étape 10 — Contrôle puis publication

1. **Valider BPMN** sur la version `1.0`. Les trois étapes du catalogue doivent correspondre au processus `balanceInquiry`.
2. **Publier**. La version publiée est figée. Une correction ultérieure passe par un brouillon.

## Vérification après publication

Deux départs du produit, sans débit.

1. Fournisseur `0011`. L'écran de saisie est `balance-account-coris-money` (le champ `alias` est présent). L'appel est `GET_BALANCE`. L'écran suivant est `balance-result`.
2. Fournisseur `0001`. L'écran de saisie reste `balance-account`. Le reste du parcours est identique.

Le solde affiché est celui renvoyé par le fournisseur. Aucun compte du grand livre ne bouge.

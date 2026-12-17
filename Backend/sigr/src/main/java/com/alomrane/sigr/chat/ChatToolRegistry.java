package com.alomrane.sigr.chat;

import com.alomrane.sigr.model.*;
import com.alomrane.sigr.model.enums.*;
import com.alomrane.sigr.repository.*;
import com.alomrane.sigr.service.MouvementService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import static com.alomrane.sigr.model.enums.RoleUtilisateur.*;

/**
 * Catalogue des outils métier exposés au LLM. Tous sont en LECTURE SEULE.
 * Les droits calquent ceux des API REST existantes (@PreAuthorize des contrôleurs) :
 * l'assistant ne doit jamais révéler plus que ce que l'interface permet de voir.
 */
@Component
@RequiredArgsConstructor
public class ChatToolRegistry {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<RoleUtilisateur> TOUS = EnumSet.allOf(RoleUtilisateur.class);
    private static final Set<RoleUtilisateur> DEMANDEURS = EnumSet.of(EMPLOYE, CHEF_SERVICE);

    private final ProduitRepository produitRepo;
    private final CategorieRepository categorieRepo;
    private final FournisseurRepository fournisseurRepo;
    private final StockPhysiqueRepository stockRepo;
    private final AlerteStockRepository alerteRepo;
    private final DemandeInterneRepository demandeRepo;
    private final JournalMouvementRepository journalRepo;
    private final CommandeAchatRepository commandeRepo;
    private final TicketSupportRepository ticketRepo;
    private final UtilisateurRepository utilisateurRepo;
    private final MouvementService mouvementService;
    private final KnowledgeBase knowledgeBase;

    private final Map<String, ChatTool> outils = new LinkedHashMap<>();

    // ───────────────────────── API publique ─────────────────────────

    /** Outils que ce rôle a le droit d'utiliser. */
    public List<ChatTool> outilsPour(RoleUtilisateur role) {
        return outils.values().stream().filter(t -> t.autorise(role)).toList();
    }

    public Optional<ChatTool> trouver(String nom) {
        return Optional.ofNullable(outils.get(nom));
    }

    /**
     * Exécute un outil pour l'utilisateur authentifié. Retourne toujours une chaîne JSON
     * (y compris en cas d'erreur) afin que le LLM puisse la reformuler.
     */
    @Transactional(readOnly = true)
    public String executer(String nom, Utilisateur utilisateur, JsonNode args) {
        ChatTool tool = outils.get(nom);
        if (tool == null) return erreur("Outil inconnu : " + nom);
        if (!tool.autorise(utilisateur.getRole()))
            return erreur("Accès refusé : votre profil n'a pas le droit d'obtenir cette information.");
        try {
            Object res = tool.handler().apply(utilisateur, args == null ? MAPPER.createObjectNode() : args);
            return MAPPER.writeValueAsString(res);
        } catch (Exception e) {
            return erreur("L'outil a échoué : " + e.getMessage());
        }
    }

    // ───────────────────────── Déclaration des outils ─────────────────────────

    @PostConstruct
    void declarer() {
        add("rechercher_produit",
                "Recherche un article du catalogue par désignation ou code article et donne son stock PHYSIQUE (la quantité en magasin, identique à celle du catalogue et des alertes), son état (NORMAL / STOCK_FAIBLE / RUPTURE), son unité, sa catégorie et son emplacement.",
                schema(prop("terme", "string", "Nom ou code de l'article recherché (ex: 'clavier', 'ART-0012')")),
                List.of("terme"), TOUS, this::rechercherProduit);

        add("produits_stock_faible",
                "Liste les articles en rupture (stock <= 0) et/ou en stock faible (stock > 0 mais <= seuil minimum), avec le stock physique de chacun. Donne TOUJOURS les totaux exacts (rupture, stock faible, stock normal, total d'articles) : utilise-les tels quels pour répondre à un « combien », sans jamais les recalculer. La liste peut être tronquée à 'limite' (voir listeComplete).",
                schema(prop("etat", "string", "RUPTURE, STOCK_FAIBLE, ou vide pour les deux"),
                       prop("limite", "integer", "Nombre maximum d'articles à lister (défaut 10, max 25)")),
                List.of(), EnumSet.of(RESPONSABLE_LOGISTIQUE), this::produitsStockFaible);

        add("alertes_stock",
                "Donne les alertes de stock actives (non traitées, non ignorées) : nombre par type (CRITIQUE, FAIBLE) et les plus récentes.",
                schema(), List.of(), EnumSet.of(RESPONSABLE_LOGISTIQUE), this::alertesStock);

        add("mes_demandes",
                "Donne les demandes de matériel de l'utilisateur connecté : nombre par statut et les plus récentes.",
                schema(prop("statut", "string", "Filtre optionnel : EN_VALIDATION, VALIDEE, REFUSEE, EN_PREPARATION ou LIVREE")),
                List.of(), DEMANDEURS, this::mesDemandes);

        add("lister_demandes",
                "Liste les demandes de matériel de toute l'organisation (numéro, demandeur, statut, date), éventuellement filtrées par statut. À utiliser pour « citez les demandes en préparation ».",
                schema(prop("statut", "string", "EN_VALIDATION, VALIDEE, REFUSEE, EN_PREPARATION ou LIVREE")),
                List.of(), EnumSet.of(RESPONSABLE_LOGISTIQUE), this::listerDemandes);

        add("demandes_a_valider",
                "Pour un chef de service : demandes de son équipe qu'il doit valider (statut EN_VALIDATION) et répartition de toutes les demandes de son périmètre par statut.",
                schema(), List.of(), EnumSet.of(CHEF_SERVICE), this::demandesAValider);

        add("statistiques_demandes",
                "Statistiques globales de toutes les demandes de matériel : nombre par statut (en validation, validées à préparer, en préparation, livrées, refusées).",
                schema(), List.of(), EnumSet.of(RESPONSABLE_LOGISTIQUE, ADMIN_SI), this::statistiquesDemandes);

        add("detail_demande",
                "Détail d'une demande à partir de son numéro : statut, priorité, motif, motif de refus, dates et lignes d'articles.",
                schema(prop("numero", "string", "Numéro de la demande, ex: DEM-2026-0001")),
                List.of("numero"), TOUS, this::detailDemande);

        add("journal_mouvements",
                "Derniers mouvements de stock inscrits au journal (entrées, sorties, ajustements) et nombre de mouvements du jour.",
                schema(), List.of(), EnumSet.of(RESPONSABLE_LOGISTIQUE), this::journalMouvements);

        add("verifier_integrite_journal",
                "Vérifie l'intégrité de la chaîne de hachage du journal des mouvements (détection de toute altération).",
                schema(), List.of(), EnumSet.of(RESPONSABLE_LOGISTIQUE, ADMIN_SI), (u, a) -> {
                    boolean ok = mouvementService.verifierIntegriteChaine();
                    return Map.of("integre", ok, "interpretation", ok
                            ? "La chaîne de hachage est valide : aucun mouvement n'a été altéré."
                            : "La chaîne est ROMPUE : au moins un mouvement a été modifié après coup.");
                });

        add("statistiques_achats",
                "Suivi des commandes d'achat : nombre par statut (EN_COURS, RECUE, ANNULEE) et commandes en cours les plus anciennes avec leur ancienneté en jours.",
                schema(), List.of(), EnumSet.of(RESPONSABLE_LOGISTIQUE), this::statistiquesAchats);

        add("chiffres_cles_catalogue",
                "Chiffres clés du référentiel : nombre d'articles, de catégories, de fournisseurs, valeur totale du stock (quantité x PMP).",
                schema(), List.of(), EnumSet.of(RESPONSABLE_LOGISTIQUE), this::chiffresCles);

        add("tickets_support",
                "Tickets de support informatique : pour un administrateur, la répartition globale par statut et les tickets en attente ; pour les autres rôles, uniquement leurs propres tickets.",
                schema(), List.of(), TOUS, this::ticketsSupport);

        add("consulter_aide",
                "Cherche dans l'aide de l'application la procédure ou l'explication correspondant à la question (comment faire X, que signifie un statut, formule du PMP, droits d'un rôle...).",
                schema(prop("sujet", "string", "La question ou les mots-clés du sujet recherché")),
                List.of("sujet"), TOUS, this::consulterAide);
    }

    // ───────────────────────── Implémentations ─────────────────────────
/** 
    private Object rechercherProduit(Utilisateur u, JsonNode a) {
        String terme = texte(a, "terme");
        if (terme.isBlank()) return Map.of("erreur", "Précisez le nom ou le code de l'article.");

        LinkedHashMap<Long, Produit> trouves = new LinkedHashMap<>();
        produitRepo.findByCodeArticle(terme.trim().toUpperCase(Locale.ROOT)).ifPresent(p -> trouves.put(p.getId(), p));
        produitRepo.findByDesignationContainingIgnoreCase(terme.trim()).forEach(p -> trouves.putIfAbsent(p.getId(), p));
        if (trouves.isEmpty()) return Map.of("resultats", List.of(), "message", "Aucun article ne correspond à '" + terme + "'.");

        boolean voirFinance = u.getRole() == RESPONSABLE_LOGISTIQUE;
        List<Map<String, Object>> liste = trouves.values().stream().limit(8).map(p -> {
            StockPhysique s = p.getStockPhysique();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", p.getCodeArticle());
            m.put("designation", p.getDesignation());
            m.put("categorie", p.getCategorie() != null ? p.getCategorie().getNom() : null);
            m.put("unite", p.getUniteMesure());
            m.put("stockDisponible", s != null ? s.getQuantiteDisponible() : BigDecimal.ZERO);
            m.put("emplacement", p.getRayonEmplacement());
            if (voirFinance && s != null) {
                m.put("stockTheorique", s.getQuantiteTheorique());
                m.put("stockReserve", s.getQuantiteReservee());
                m.put("seuilMinimum", p.getQuantiteMin());
                m.put("pmp", s.getPmpActuel() != null ? s.getPmpActuel().setScale(2, RoundingMode.HALF_UP) : null);
            }
            return m;
        }).toList();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("nombreTrouves", trouves.size());
        res.put("resultats", liste);
        return res;
    }
*/



    // ───────────── Stock : une seule définition (identique au catalogue et aux alertes) ─────────────
    // « stock » = quantiteTheorique (stock PHYSIQUE).  RUPTURE : <= 0.  STOCK_FAIBLE : > 0 et <= seuil minimum.
    // Règle IDENTIQUE à CatalogueService.computeStatus et AlerteGenerationService : la quantité ET le seuil sont
    // tronqués en entiers (intValue) avant comparaison, et un article sans ligne de stock compte pour 0.
    // Ainsi le chatbot, le catalogue et les alertes donnent les mêmes totaux.

    private static BigDecimal stockPhysique(Produit p) {
        StockPhysique s = p.getStockPhysique();
        return s == null || s.getQuantiteTheorique() == null ? BigDecimal.ZERO : s.getQuantiteTheorique();
    }

    private static int quantiteEntiere(Produit p) {
        StockPhysique s = p.getStockPhysique();
        return s != null && s.getQuantiteTheorique() != null ? s.getQuantiteTheorique().intValue() : 0;
    }

    private static int seuilEntier(Produit p) {
        return p.getQuantiteMin() != null ? p.getQuantiteMin().intValue() : 0;
    }

    private static String etatStock(Produit p) {
        int q = quantiteEntiere(p);
        if (q <= 0) return "RUPTURE";
        return q <= seuilEntier(p) ? "STOCK_FAIBLE" : "NORMAL";
    }

    private Object rechercherProduit(Utilisateur u, JsonNode a) {
        String terme = texte(a, "terme").trim();
        if (terme.isBlank()) {
            return Map.of("erreur", "Précisez le nom ou le code de l'article.");
        }

        // 1. Priorité au code article exact ; 2. sinon recherche par désignation
        LinkedHashMap<Long, Produit> trouves = new LinkedHashMap<>();
        Optional<Produit> parCode = produitRepo.findByCodeArticle(terme.toUpperCase(Locale.ROOT));
        if (parCode.isPresent()) {
            trouves.put(parCode.get().getId(), parCode.get());
        } else {
            produitRepo.findByDesignationContainingIgnoreCase(terme)
                    .forEach(p -> trouves.putIfAbsent(p.getId(), p));
        }

        if (trouves.isEmpty()) rechercheTolerante(terme).forEach(p -> trouves.putIfAbsent(p.getId(), p));

        if (trouves.isEmpty()) {
            return Map.of("nombreTrouves", 0, "resultats", List.of(),
                    "message", "Aucun article ne correspond à '" + terme + "'.");
        }

        boolean estLogisticien = u.getRole() == RESPONSABLE_LOGISTIQUE;

        List<Map<String, Object>> liste = trouves.values().stream().limit(8).map(p -> {
            StockPhysique s = p.getStockPhysique();
            BigDecimal qte = stockPhysique(p);
            String etat = etatStock(p);

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", p.getCodeArticle());
            m.put("designation", p.getDesignation());
            m.put("categorie", p.getCategorie() != null ? p.getCategorie().getNom() : null);
            m.put("unite", p.getUniteMesure());

            if (estLogisticien) {
                m.put("stockPhysique", qte);
                m.put("etat", etat);
                if (qte.signum() < 0) {
                    m.put("anomalie", "Stock négatif : à vérifier (ajustement manuel ?)");
                }
                m.put("emplacement", p.getRayonEmplacement());
                m.put("seuilMinimum", p.getQuantiteMin());
                m.put("pmp", s != null && s.getPmpActuel() != null
                        ? s.getPmpActuel().setScale(2, RoundingMode.HALF_UP) : null);
            } else {
                m.put("disponibilite", "RUPTURE".equals(etat) ? "En rupture" : "Disponible");
            }
            return m;
        }).toList();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("nombreTrouves", trouves.size());
        res.put("resultats", liste);
        res.put("listeLimitee", trouves.size() > 8);
        if (trouves.size() > 1) {
            res.put("message", "Plusieurs articles correspondent à cette désignation. "
                    + "Présentez leurs codes et demandez à l'utilisateur de préciser la référence.");
        }
        return res;
    }

    /** Recherche insensible aux accents, au pluriel et à l'ordre des mots (« stylos » trouve « Stylo bille bleu »). */
    private List<Produit> rechercheTolerante(String terme) {
        List<String> mots = new ArrayList<>();
        for (String m : KnowledgeBase.normaliser(terme).split("[^a-z0-9]+")) {
            if (m.length() < 2) continue;
            if (m.length() > 3 && (m.endsWith("s") || m.endsWith("x"))) m = m.substring(0, m.length() - 1);
            mots.add(m);
        }
        if (mots.isEmpty()) return List.of();
        return produitRepo.findAll().stream().filter(p -> {
            String cible = KnowledgeBase.normaliser((p.getDesignation() == null ? "" : p.getDesignation()) + " "
                    + (p.getCodeArticle() == null ? "" : p.getCodeArticle()));
            return mots.stream().allMatch(cible::contains);
        }).limit(8).toList();
    }

    private Object produitsStockFaible(Utilisateur u, JsonNode a) {
        int limite = entier(a, "limite", 10, 1, 25);
        String filtre = texte(a, "etat").trim().toUpperCase(Locale.ROOT);
        if (!filtre.equals("RUPTURE") && !filtre.equals("STOCK_FAIBLE")) filtre = "TOUS";

        // Tout est classé avec la même règle que le catalogue et les alertes (voir etatStock).
        List<Produit> tous = produitRepo.findAllWithStock();
        long ruptures = 0, faibles = 0, normaux = 0, sansLigneDeStock = 0;
        List<Produit> concernes = new ArrayList<>();
        for (Produit p : tous) {
            if (p.getStockPhysique() == null) sansLigneDeStock++;
            String etat = etatStock(p);
            switch (etat) {
                case "RUPTURE" -> ruptures++;
                case "STOCK_FAIBLE" -> faibles++;
                default -> normaux++;
            }
            boolean retenu = switch (filtre) {
                case "RUPTURE" -> etat.equals("RUPTURE");
                case "STOCK_FAIBLE" -> etat.equals("STOCK_FAIBLE");
                default -> !etat.equals("NORMAL");
            };
            if (retenu) concernes.add(p);
        }

        // Les plus critiques d'abord ; à égalité, ordre alphabétique du code (résultat stable d'un appel à l'autre).
        concernes.sort(Comparator.comparing(ChatToolRegistry::stockPhysique)
                .thenComparing(p -> p.getCodeArticle() == null ? "" : p.getCodeArticle()));

        List<Map<String, Object>> liste = concernes.stream().limit(limite).map(p -> {
            BigDecimal q = stockPhysique(p);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", p.getCodeArticle());
            m.put("designation", p.getDesignation());
            m.put("stockPhysique", q);
            m.put("seuilMinimum", p.getQuantiteMin());
            m.put("etat", etatStock(p));
            if (q.signum() < 0) {
                m.put("anomalie", "Stock négatif : à vérifier");
            }
            return m;
        }).toList();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("filtre", filtre);
        res.put("totalArticles", tous.size());
        res.put("articlesEnRupture", ruptures);
        res.put("articlesStockFaible", faibles);
        res.put("articlesStockNormal", normaux);
        if (sansLigneDeStock > 0) {
            res.put("dontSansLigneDeStock", sansLigneDeStock);   // comptés en rupture, comme dans le catalogue
        }
        res.put("totalPourCeFiltre", concernes.size());
        res.put("articlesListes", liste.size());
        res.put("listeComplete", liste.size() >= concernes.size());
        res.put("articles", liste);
        return res;
    }

    private Object alertesStock(Utilisateur u, JsonNode a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("critiques", alerteRepo.countByTypeAndTraiteeFalseAndIgnoreeFalse(AlerteType.CRITIQUE));
        m.put("faibles", alerteRepo.countByTypeAndTraiteeFalseAndIgnoreeFalse(AlerteType.FAIBLE));
        m.put("recentes", alerteRepo.findTop10ByTraiteeFalseAndIgnoreeFalseOrderByDateCreationDesc().stream()
                .map(al -> Map.of("type", String.valueOf(al.getType()), "message", String.valueOf(al.getMessage()),
                        "date", String.valueOf(al.getDateCreation())))
                .toList());
        return m;
    }

    private Object mesDemandes(Utilisateur u, JsonNode a) {
        Employe e = employeDe(u);
        List<DemandeInterne> toutes = demandeRepo.findByEmployeIdOrderByDateDemandeDesc(e.getId());
        String filtre = texte(a, "statut").toUpperCase(Locale.ROOT);
        List<DemandeInterne> vues = filtre.isBlank() ? toutes
                : toutes.stream().filter(d -> d.getStatut() != null && d.getStatut().name().equals(filtre)).toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", toutes.size());
        m.put("parStatut", repartition(toutes));
        m.put("demandes", vues.stream().limit(10).map(d -> resume(d, false)).toList());
        return m;
    }

    private Object listerDemandes(Utilisateur u, JsonNode a) {
        String filtre = texte(a, "statut").trim().toUpperCase(Locale.ROOT);
        List<DemandeInterne> liste;
        if (filtre.isBlank()) {
            liste = demandeRepo.findAll(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "dateDemande"));
        } else {
            StatutDemande statut;
            try {
                statut = StatutDemande.valueOf(filtre);
            } catch (IllegalArgumentException e) {
                return Map.of("erreur", "Statut inconnu : " + filtre);
            }
            liste = demandeRepo.findByStatutOrderByDateDemandeDesc(statut);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", liste.size());
        m.put("demandes", liste.stream().limit(15).map(d -> resume(d, true)).toList());
        if (liste.size() > 15) m.put("note", "Seules les 15 plus récentes sont affichées.");
        return m;
    }

    private Object demandesAValider(Utilisateur u, JsonNode a) {
        Employe chef = employeDe(u);
        List<DemandeInterne> toutes = demandeRepo.findByValideurIdOrderByDateDemandeDesc(chef.getId());
        List<DemandeInterne> aValider = toutes.stream().filter(d -> d.getStatut() == StatutDemande.EN_VALIDATION).toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enAttenteDeVotreValidation", aValider.size());
        m.put("parStatut", repartition(toutes));
        m.put("aValider", aValider.stream().limit(10).map(d -> resume(d, true)).toList());
        return m;
    }

    private Object statistiquesDemandes(Utilisateur u, JsonNode a) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (StatutDemande s : StatutDemande.values()) m.put(s.name(), demandeRepo.countByStatut(s));
        return Map.of("parStatut", m, "total", m.values().stream().mapToLong(Long::longValue).sum(),
                "aPreparerParLaLogistique", m.get("VALIDEE") + m.get("EN_PREPARATION"));
    }

    private Object detailDemande(Utilisateur u, JsonNode a) {
        String numero = texte(a, "numero").trim();
        DemandeInterne d = demandeRepo.findByNumeroDemande(numero).orElse(null);
        // Message identique si la demande n'existe pas ou n'est pas accessible : pas de fuite d'existence.
        String introuvable = "Aucune demande accessible avec le numéro '" + numero + "'.";
        if (d == null || !peutVoir(u, d)) return Map.of("erreur", introuvable);

        Map<String, Object> m = new LinkedHashMap<>(resume(d, u.getRole() != EMPLOYE));
        m.put("motif", d.getMotif());
        m.put("motifRefus", d.getMotifRejet());
        m.put("dateValidation", d.getDateValidation() != null ? d.getDateValidation().toString() : null);
        m.put("lignes", d.getLignes().stream().map(l -> {
            Map<String, Object> lm = new LinkedHashMap<>();
            lm.put("article", l.getProduit() != null ? l.getProduit().getDesignation() : null);
            lm.put("quantiteDemandee", l.getQuantiteDemandee());
            lm.put("quantiteAccordee", l.getQuantiteAccordee());
            return lm;
        }).toList());
        return m;
    }

    private Object journalMouvements(Utilisateur u, JsonNode a) {
        LocalDateTime debut = LocalDate.now().atStartOfDay();
        long aujourdhui = journalRepo.countByDateMouvementBetween(debut, debut.plusDays(1).minusNanos(1));
        List<Map<String, Object>> derniers = journalRepo.findTop5ByOrderByDateMouvementDescIdDesc().stream().map(j -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", j.getCodeUnique());
            m.put("type", j.getType() != null ? j.getType().name() : null);
            m.put("date", j.getDateMouvement() != null ? j.getDateMouvement().toString() : null);
            m.put("referenceDocument", j.getReferenceDocument());
            return m;
        }).toList();
        return Map.of("mouvementsAujourdhui", aujourdhui, "total", journalRepo.count(), "derniers", derniers);
    }

    private Object statistiquesAchats(Utilisateur u, JsonNode a) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (StatutCommande s : StatutCommande.values()) m.put(s.name(), commandeRepo.countByStatut(s));
        LocalDate auj = LocalDate.now();
        List<Map<String, Object>> enCours = commandeRepo.findTop10ByStatutOrderByDateCommandeAsc(StatutCommande.EN_COURS).stream().map(c -> {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("reference", c.getReference());
            cm.put("fournisseur", c.getFournisseur());
            cm.put("dateCommande", c.getDateCommande() != null ? c.getDateCommande().toString() : null);
            cm.put("joursDepuisLaCommande", c.getDateCommande() != null ? ChronoUnit.DAYS.between(c.getDateCommande(), auj) : null);
            cm.put("montant", c.getMontantMarche());
            return cm;
        }).toList();
        return Map.of("parStatut", m, "enCoursLesPlusAnciennes", enCours,
                "remarque", "Aucune date de livraison prévue n'est enregistrée : on ne peut pas déterminer officiellement qu'une commande est « en retard », seulement son ancienneté.");
    }

    private Object chiffresCles(Utilisateur u, JsonNode a) {
        BigDecimal valeur = stockRepo.findAll().stream()
                .filter(s -> s.getQuantiteTheorique() != null && s.getPmpActuel() != null)
                .map(s -> s.getQuantiteTheorique().multiply(s.getPmpActuel()))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("articles", produitRepo.count());
        m.put("categories", categorieRepo.count());
        m.put("fournisseurs", fournisseurRepo.count());
        m.put("valeurTotaleStockMAD_HT", valeur);
        return m;
    }

    private Object ticketsSupport(Utilisateur u, JsonNode a) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (u.getRole() == ADMIN_SI) {
            Map<String, Long> par = new LinkedHashMap<>();
            for (StatutTicket s : StatutTicket.values()) par.put(s.name(), ticketRepo.countByStatut(s));
            m.put("parStatut", par);
            m.put("enAttente", ticketRepo.findByStatutOrderByDateCreationAsc(StatutTicket.EN_ATTENTE).stream().limit(10)
                    .map(t -> Map.of("id", t.getId(), "sujet", t.getSujet(), "priorite", String.valueOf(t.getPriorite()),
                            "date", String.valueOf(t.getDateCreation()))).toList());
        } else {
            Utilisateur moi = utilisateurRepo.findById(u.getId()).orElseThrow();
            List<TicketSupport> mes = ticketRepo.findByUtilisateurOrderByDateCreationDesc(moi);
            m.put("mesTickets", mes.stream().limit(10)
                    .map(t -> Map.of("id", t.getId(), "sujet", t.getSujet(), "statut", String.valueOf(t.getStatut()),
                            "reponseRecue", t.getReponse() != null && !t.getReponse().isBlank())).toList());
            m.put("total", mes.size());
        }
        return m;
    }

    private Object consulterAide(Utilisateur u, JsonNode a) {
        var fiches = knowledgeBase.rechercher(texte(a, "sujet"), u.getRole(), 2);
        if (fiches.isEmpty())
            return Map.of("resultats", List.of(), "message", "Aucune fiche d'aide ne correspond. Dites à l'utilisateur que vous n'avez pas cette information.");
        return Map.of("resultats", fiches.stream().map(f -> Map.of("titre", f.titre(), "contenu", f.contenu())).toList());
    }

    // ───────────────────────── Utilitaires ─────────────────────────

    /** Rattache l'utilisateur à une session persistante pour accéder à son employé (lazy). */
    private Employe employeDe(Utilisateur u) {
        Utilisateur moi = utilisateurRepo.findById(u.getId()).orElseThrow();
        if (moi.getEmploye() == null) throw new IllegalStateException("Aucun employé rattaché à ce compte.");
        return moi.getEmploye();
    }

    private boolean peutVoir(Utilisateur u, DemandeInterne d) {
        switch (u.getRole()) {
            case RESPONSABLE_LOGISTIQUE, ADMIN_SI:
                return true;
            case CHEF_SERVICE: {
                Long moi = employeDe(u).getId();
                return (d.getEmploye() != null && moi.equals(d.getEmploye().getId()))
                        || (d.getValideur() != null && moi.equals(d.getValideur().getId()));
            }
            default: {
                Long moi = employeDe(u).getId();
                return d.getEmploye() != null && moi.equals(d.getEmploye().getId());
            }
        }
    }

    private Map<String, Object> resume(DemandeInterne d, boolean avecDemandeur) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("numero", d.getNumeroDemande());
        m.put("statut", d.getStatut() != null ? d.getStatut().name() : null);
        m.put("priorite", d.getPriorite() != null ? d.getPriorite().name() : null);
        m.put("date", d.getDateDemande() != null ? d.getDateDemande().toString() : null);
        m.put("nombreArticles", d.getLignes().size());
        if (avecDemandeur && d.getEmploye() != null)
            m.put("demandeur", d.getEmploye().getPrenom() + " " + d.getEmploye().getNom());
        return m;
    }

    private Map<String, Long> repartition(List<DemandeInterne> l) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (StatutDemande s : StatutDemande.values()) m.put(s.name(), 0L);
        l.stream().filter(d -> d.getStatut() != null).collect(Collectors.groupingBy(d -> d.getStatut().name(), Collectors.counting()))
                .forEach(m::put);
        return m;
    }

    private void add(String nom, String description, ObjectNode params, List<String> requis,
                     Set<RoleUtilisateur> roles, ChatTool.Handler h) {
        if (!requis.isEmpty()) {
            var arr = params.putArray("required");
            requis.forEach(arr::add);
        }
        outils.put(nom, new ChatTool(nom, description, params, roles, h));
    }

    private static ObjectNode schema(ObjectNode... props) {
        ObjectNode s = MAPPER.createObjectNode();
        s.put("type", "object");
        ObjectNode p = s.putObject("properties");
        for (ObjectNode prop : props) prop.fieldNames().forEachRemaining(n -> p.set(n, prop.get(n)));
        return s;
    }

    private static ObjectNode prop(String nom, String type, String description) {
        ObjectNode o = MAPPER.createObjectNode();
        o.putObject(nom).put("type", type).put("description", description);
        return o;
    }

    private static String texte(JsonNode a, String champ) {
        JsonNode n = a.get(champ);
        return n == null || n.isNull() ? "" : n.asText("");
    }

    private static int entier(JsonNode a, String champ, int defaut, int min, int max) {
        JsonNode n = a.get(champ);
        int v = (n != null && n.canConvertToInt()) ? n.asInt() : defaut;
        return Math.max(min, Math.min(max, v));
    }

    private static String erreur(String message) {
        try { return MAPPER.writeValueAsString(Map.of("erreur", message)); }
        catch (Exception e) { return "{\"erreur\":\"erreur interne\"}"; }
    }
}

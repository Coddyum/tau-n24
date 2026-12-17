# tau-n24

**Prévision probabiliste du rythme veille-sommeil dans le trouble circadien non-24 heures (N24).**

Application Android qui estime la période circadienne propre $\tau$ d'une personne en libre cours
à partir de ses nuits enregistrées, puis projette sur 60 jours les plages de sommeil et d'éveil
avec, pour chaque jour, une probabilité calibrée que l'horaire prévu soit juste à ±1 h.
Tout le calcul est local : aucun réseau, aucun compte, aucune sauvegarde cloud.

> **Pas un dispositif médical.** Les prévisions et les effets mesurés sont des statistiques
> descriptives sur les nuits de l'utilisateur. Ils ne remplacent ni un diagnostic ni le suivi
> d'un centre du sommeil.

---

## 1. Contexte

Le trouble du rythme veille-sommeil non-24 heures (*Non-24-Hour Sleep-Wake Rhythm Disorder*,
ICSD-3 ; anciennement **syndrome hypernycthéméral**) se caractérise par une horloge circadienne
qui ne se synchronise pas sur le cycle de 24 h. Le sommeil dérive alors chaque jour d'un intervalle
à peu près constant, et fait le tour du cadran en quelques semaines.

- Chez l'adulte voyant synchronisé, la période intrinsèque mesurée en protocole de
  désynchronisation forcée est proche de 24,2 h [1, 2].
- Dans la plus grande série clinique de patients N24 voyants (57 cas), la période veille-sommeil
  moyenne était d'environ 24,9 h, avec une majorité d'hommes et un début à l'adolescence [3].
- Le diagnostic repose sur un agenda du sommeil ou une actimétrie d'**au moins 14 jours** montrant
  la dérive [4]. C'est aussi la durée à partir de laquelle l'application considère son modèle calibré.

Le problème pratique est la planification : sans modèle, il est difficile de savoir à plus de
quelques jours quand on sera éveillé. L'application traite ce problème comme une prévision
météorologique : un état estimé, une tendance, et une incertitude qui croît avec l'horizon.

## 2. Données collectées

| Signal | Source | Usage |
| --- | --- | --- |
| Début de tentative | bouton « Dormir » / « Sieste » | borne inférieure de l'endormissement |
| Tel posé | historique verrouillage (`UsageStatsManager`, événements `KEYGUARD_*`) | début réel du repos |
| « Pas encore endormi » | bouton, y compris depuis l'écran verrouillé | repousse l'endormissement estimé |
| Réveil | bouton « Réveillé » | fin de l'épisode |
| Faux réveil | « Je me rendors » | prolonge l'épisode |
| Tentative avortée | « Je me relève » | exclue des épisodes de sommeil |
| Caféine, lumière forte | journal ponctuel | analyses d'effet (§ 5) |

**Garde « tel posé ».** Le début du repos est le début de la première période verrouillée
d'au moins 30 min après l'appui sur « Dormir » ; le temps passé sur le téléphone au lit n'est donc
pas compté comme du sommeil. L'endormissement est estimé à ce repos + 15 min (latence fixe :
l'utilisateur ne peut pas la mesurer lui-même de façon fiable).

**Nuits oubliées.** Une période verrouillée de 4 à 16 h sans aucune session enregistrée est proposée
comme nuit possible ; l'utilisateur confirme ou refuse.

## 3. Modèle

### 3.1 Épisodes et marqueur de phase

Les sessions de sommeil principal sont fusionnées en épisodes quand l'éveil intermédiaire dure
moins de 3 h ; les épisodes de moins de 2 h de sommeil sont exclus. Deux épisodes dont les milieux sont à moins
de 12 h (un demi-cycle) forment une nuit coupée en deux : le plus long donne l'horaire du cycle, et le sommeil
des deux s'additionne (compter deux cycles gonflait sinon la marge d'erreur de plusieurs heures). Le marqueur de phase de
l'épisode $i$ est son milieu $t_i$ (milieu entre endormissement estimé et réveil), plus stable que
l'endormissement seul.

### 3.2 Période

Chaque épisode reçoit un numéro de cycle $k_i$ obtenu en déroulant la phase :

$$k_{i+1} = k_i + \operatorname{round}\!\left(\frac{t_{i+1}-t_i}{\hat P}\right)$$

ce qui tolère les nuits manquantes. On ajuste ensuite par moindres carrés pondérés

$$t_i = a + P\,k_i + r_i, \qquad w_i = 2^{-\text{âge}_i / 21\,\text{j}}$$

avec un *a priori* faible sur la pente (régression ridge vers $P_0 = 24{,}7$ h, poids $\lambda = 2$) :

$$\hat P = \frac{S_{kt} + \lambda P_0}{S_{kk} + \lambda}$$

Le déroulement et l'ajustement sont itérés trois fois. La dérive affichée est $\hat P - 24$ h ;
la durée de sommeil est la moyenne pondérée des épisodes ; l'éveil moyen est $\hat P - \bar D$.

### 3.3 Décomposition de l'erreur

Les résidus sont modélisés comme la somme d'un bruit nuit à nuit (variance $\sigma_e^2$, ne
s'accumule pas) et d'une marche aléatoire de la phase (variance $q^2$ par cycle, s'accumule).
Pour un tel processus :

$$\operatorname{Var}(r_{i+1}-r_i) = q^2 + 2\sigma_e^2, \qquad \operatorname{Var}(r_{i+2}-r_i) = 2q^2 + 2\sigma_e^2$$

d'où les estimateurs $\hat q^2 = 1{,}6\,(V_2 - V_1)$ et $\hat\sigma_e^2 = (V_1 - \hat q^2)/2$, bornés
inférieurement (10 et 15 min d'écart-type). Le facteur 1,6 compense la part de marche aléatoire
absorbée par l'ajustement linéaire.

### 3.4 Caféine

La dérive $\hat P$ est estimée sur des nuits où l'utilisateur consomme des stimulants : elle décrit donc
le rythme **tel qu'il est vécu**, pas la période intrinsèque mesurée en protocole sans caféine. Ce qui reste
à modéliser est l'**écart** d'une nuit à l'autre. La caféine encore présente à l'endormissement $c_i$
(§ 5, modèle de Bateman à deux vitesses) entre comme covariable des résidus, par régression ridge pondérée
sur l'écart à la moyenne $\tilde c_i = c_i - \bar c$ :

$$\hat\beta = \frac{\sum_i w_i\,\tilde c_i\,r_i}{\sum_i w_i\,\tilde c_i^{\,2} + \lambda_c \sum_i w_i},
\qquad \lambda_c = (40\ \text{mg})^2$$

$\hat\beta$ est borné à 50 min / 100 mg et n'est estimé qu'à partir de 8 nuits exploitables et d'un
écart-type de $c_i$ d'au moins 25 mg ; sinon $\hat\beta = 0$ et rien ne change. Les résidus corrigés
$r_i - \hat\beta\,\tilde c_i$ alimentent la décomposition de l'erreur (§ 3.3), ce qui **resserre** la marge
quand la caféine explique une part de la dispersion. La correction $\hat\beta\,\tilde c$ n'est appliquée
qu'à la nuit à venir, pour laquelle les prises sont connues (bornée à ±90 min) ; au-delà, l'horizon suppose
une consommation habituelle. Le sens est celui attendu : l'effet retardant de la caféine du soir sur la
phase circadienne est documenté [5].

### 3.5 Prévision

Pour le cycle $k$, à $c = k - k_{\text{dernier}}$ cycles d'horizon :

$$\hat t_k = \hat a + \hat P\,k + r_{\text{dernier}}\,\rho^{\,c}$$

où $\rho \in [0; 0{,}9]$ est l'autocorrélation d'ordre 1 des résidus : le court terme suit l'état
récent, le long terme rejoint la tendance. L'incertitude du milieu de sommeil vaut

$$\sigma^2(c) = \Big[\sigma_e^2\big(1 + \tfrac{1}{n_\text{eff}}\big) + c\,q^2 + c^2\,\operatorname{Var}(\hat P)\Big]\Big(1 + \tfrac{3}{n}\Big),
\qquad \operatorname{Var}(\hat P) = \frac{q^2}{n_\text{eff}} + \frac{s^2}{S_{kk}+\lambda}$$

Le terme $c^2\,\operatorname{Var}(\hat P)$ (erreur sur la dérive elle-même, multipliée par l'horizon)
domine au-delà de deux semaines. Endormissement et réveil prévus valent $\hat t_k \mp \bar D/2$.

### 3.6 Grandeurs affichées

- **Probabilité d'être endormi** à l'instant $t$ :
  $p(t) = \Phi\!\left(\frac{t-\text{endormissement}}{\sigma}\right)\left[1-\Phi\!\left(\frac{t-\text{réveil}}{\sigma}\right)\right]$.
  Elle colore la frise : lavande si $p > 0{,}5$, voile sable sinon, opacité $|2p-1|$.
- **Fiabilité du jour** : probabilité que l'endormissement réel tombe à ±1 h de la prévision,
  $\operatorname{erf}\!\left(\frac{1\,\text{h}}{\sigma\sqrt 2}\right)$.
- **Créneau sûr** : plage d'éveil resserrée de $1{,}3\,\sigma$ à chaque bord prévu
  (≈ 90 % par bord, ≈ 80 % sur la plage entière).
- **Trop tôt pour prévoir** : au-delà de $\sigma > 4$ h, aucune heure n'est affichée pour le jour
  (fiabilité < 20 %) ; l'accueil montre alors les dernières nuits réelles.
- **Conditionnement à l'instant présent** : si l'endormissement prévu est passé sans session
  en cours, la prévision est décalée à maintenant + 15 min ; pendant une session, le réveil
  prévu part de l'endormissement réel.

## 4. Validation

### 4.1 Calibration de la fiabilité affichée

Simulation : $\tau = 24{,}8$ h, 30 nuits d'apprentissage, 60 tirages par profil, endormissement
réel = tendance + marche aléatoire + bruit. On compare la fiabilité moyenne annoncée à la
fréquence réelle des prévisions justes à ±1 h (`CalibrationTest`).

| Horizon | Bruit 0,7 h · marche 0,4 h/j | Bruit 0,4 h · marche 0,2 h/j | Bruit 1,0 h · marche 0,6 h/j |
| --- | --- | --- | --- |
| | annoncé / réel | annoncé / réel | annoncé / réel |
| J+1 | 69 % / 67 % | 87 % / 95 % | 54 % / 53 % |
| J+3 | 58 % / 47 % | 78 % / 80 % | 44 % / 32 % |
| J+5 | 51 % / 53 % | 71 % / 85 % | 39 % / 33 % |
| J+10 | 42 % / 38 % | 59 % / 68 % | 32 % / 23 % |
| J+20 | 31 % / 27 % | 44 % / 47 % | 24 % / 22 % |
| J+30 | 25 % / 17 % | 35 % / 38 % | 19 % / 13 % |
| J+45 | 19 % / 15 % | 26 % / 30 % | 15 % / 7 % |
| J+60 | 15 % / 7 % | 21 % / 18 % | 12 % / 5 % |

Écart absolu moyen : 5,8 points ; maximum : 14 points. Le test échoue si un écart dépasse 15 points.
Une première version sans le terme $c^2\,\operatorname{Var}(\hat P)$ annonçait 20 % à J+60 pour
7 % réels.

### 4.2 Estimation de la période

Sur 40 simulations (τ = 24,8 h, bruit 0,7 h, marche 0,4 h/j, 30 nuits), la période estimée
moyenne est 24,79 h et l'erreur absolue moyenne sur l'endormissement est de 0,8 à 1,0 h
de J+1 à J+5 (`PredictorTest`).

## 5. Analyses d'effet (caféine, lumière)

Pour chaque épisode, le **retard d'endormissement** $\delta_i$ est l'écart entre l'endormissement
observé et la tendance du modèle.

- **Caféine** : la quantité encore présente à l'endormissement suit un modèle à un compartiment avec
  absorption d'ordre 1 (Bateman), à deux vitesses — libération immédiate (pic ≈ 1 h) et libération
  lente / microencapsulée (pic ≈ 4 h) — et une demi-vie d'élimination de 5 h. La sensibilité
  $\hat\beta$ (min par 100 mg) est estimée par la régression du § 3.4 et affichée telle quelle ;
  tant qu'elle n'est pas estimable, l'app retombe sur une comparaison de moyennes entre les nuits
  au-dessus et en dessous de 50 mg résiduels.
- **Lumière forte** : décalage d'une nuit à la suivante $\Delta = \delta_{b} - \delta_{a}$, comparé
  selon qu'une exposition a eu lieu dans les 3 h suivant le réveil (**matin biologique**) ou dans
  les 4 h précédant l'endormissement suivant (**soir biologique**). Ces fenêtres sont définies
  sur le cycle propre de l'utilisateur, pas sur l'horloge murale, conformément à la courbe de
  réponse de phase à la lumière (avance le matin biologique, retard le soir biologique) [6].

Un effet n'est affiché qu'avec au moins 3 cycles dans chaque groupe. Il s'agit de comparaisons
observationnelles : pas de randomisation, facteurs confondants possibles (fatigue, contexte),
aucune conclusion causale.

## 6. Limites

- Le sommeil comportemental est un **proxy** de la phase circadienne : sans mélatonine (DLMO) ni
  température centrale, le masquage par les contraintes sociales n'est pas séparable du rythme.
- Le modèle suppose une période constante perturbée par une marche aléatoire ; les épisodes de
  coordination relative (ralentissement de la dérive à certaines phases) et les changements de
  traitement ne sont pas modélisés.
- La latence d'endormissement est fixée à 15 min après le tel posé.
- La fiabilité porte sur l'endormissement ; l'incertitude du réveil est du même ordre.
- La calibration est validée sur données simulées, pas encore sur des données réelles de patients.

## 7. Confidentialité

Données stockées dans un fichier JSON du stockage privé de l'application ; sauvegarde Android
désactivée (`allowBackup="false"`) ; aucune permission réseau. L'accès aux données d'utilisation
sert uniquement à lire les événements de verrouillage, à la demande.

## 8. Compiler et installer

Prérequis : JDK 17, Android SDK (API 36). Aucune dépendance hors SDK (JUnit pour les tests).

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

| Fichier | Rôle |
| --- | --- |
| `Predictor.kt` | Épisodes, régression pondérée, covariable caféine, décomposition de l'erreur, prévisions |
| `Caffeine.kt` | Pharmacocinétique à deux vitesses, doses par produit |
| `Timeline.kt` | Frise réel + prévu, plages éveillées, créneau sûr |
| `Insights.kt` | Effets caféine / lumière, détection des nuits oubliées |
| `LockGuard.kt`, `Usage.kt` | Garde « tel posé » à partir des événements de verrouillage |
| `Notif.kt`, `Glance.kt` | Écran verrouillé, tuile rapide, widget |
| `Store.kt`, `Demo.kt` | Stockage local, jeu de démonstration fictif |
| `MainActivity.kt` | Accueil : prochain sommeil, 7 jours, journal |
| `CalendarActivity.kt`, `RhythmActivity.kt`, `HistoryActivity.kt` | Calendrier, rythme et effets, historique |
| `Days.kt`, `DaysView.kt`, `Ui.kt` | Lignes et fiches de jour, frise, palette et composants |

Les fonctions de calcul (`Predictor`, `Timeline`, `Insights`, `LockGuard`) sont en Kotlin pur,
sans dépendance Android, et couvertes par les tests JVM.

## Références

1. Czeisler CA *et al.* Stability, precision, and near-24-hour period of the human circadian pacemaker. *Science*. 1999;284(5423):2177-2181.
2. Duffy JF *et al.* Sex difference in the near-24-hour intrinsic period of the human circadian timing system. *PNAS*. 2011;108(Suppl 3):15602-15608.
3. Hayakawa T *et al.* Clinical analyses of sighted patients with non-24-hour sleep-wake syndrome: a study of 57 consecutively diagnosed cases. *Sleep*. 2005;28(8):945-952.
4. American Academy of Sleep Medicine. *International Classification of Sleep Disorders*, 3rd ed. (ICSD-3). Darien, IL; 2014.
5. Burke TM *et al.* Effects of caffeine on the human circadian clock in vivo and in vitro. *Science Translational Medicine*. 2015;7(305):305ra146.
6. Khalsa SBS *et al.* A phase response curve to single bright light pulses in human subjects. *Journal of Physiology*. 2003;549(3):945-952.

## Crédits et licence

Icônes : tracés issus de [Material Icons](https://github.com/google/material-design-icons)
(Google, licence Apache 2.0). Code sous licence MIT, voir [LICENSE](LICENSE).

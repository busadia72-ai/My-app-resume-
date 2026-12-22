# REFACTOR-REPORT — v483 → v484

## Fait
- Sources séparées : 38 fichiers JS + CSS, dans l’ordre d’origine. `python3 build.py` reconstruit le fichier unique (aller-retour vérifié identique).
- Les noms sont ceux des blocs d’origine, pas audio/synth/seq : les blocs mélangent les rôles, les redécouper changerait l’ordre d’initialisation.
- Les moteurs `text/plain` et les petits scripts restent inline (lus via textContent).
- Livrer v484.html, pas src/index.html : « sauvegarder l’app » reconstruit le fichier à partir des scripts inline.

## Correctifs
- abu_boot : l’effacement après 5 s existait déjà. Ajout : effacement aussi sur pagehide si l’interface est construite.
- Store : flush immédiat après enregistrement et suppression (boutons principaux) d’un son utilisateur ; échec d’écriture journalisé une fois. Un kill brutal peut encore perdre les ~400 ms précédentes (autres réglages).
- v30dbg : actif seulement avec ?debug=1 (sinon « رسائل المتصفح » affiche « لا شيء »).

## Non fait / conservé (preuve insuffisante)
- Code mort, doublons, listeners doubles, try/catch silencieux, styles inline, console.log (10) : rien supprimé, faute d’inventaire prouvé.
- vkeys() : inchangé ; le séparer modifierait key()/length.
- v101seed : ne bloquait pas le boot (le store garde les valeurs en mémoire) ; non déplacé à la main.
- Renommage et copie du menu ✎ (renommer/supprimer) : sauvegarde différée de 400 ms comme avant.

## Tests automatiques (Chromium, ouverture seule)
v483, v484 et src/index.html : 16 touches, 8 pads, même nombre de boutons, aucune erreur de page. Le son, le MIDI et l’APK ne sont pas testés.

## À tester à la main
1. Audio : jouer une touche, puis un pad.
2. Presets : enregistrer un son, fermer aussitôt, rouvrir.
3. Séquenceur : poser des pas, lancer, arrêter.
4. Thème : changer, recharger.
5. MIDI : brancher, jouer.
6. Stockage : ouvrir avec votre profil, vérifier les sons.
7. Export : « sauvegarder l’app », ouvrir le fichier obtenu.

## Clés présentes dans le code (aucune renommée)
abu_boot, abusanj_adaptive, abusanj_all, abusanj_allKB, abusanj_autoroot, abusanj_banktab, abusanj_bankwt, abusanj_bench, abusanj_captures, abusanj_dclevel, abusanj_declick, abusanj_declive, abusanj_dx7off, abusanj_fav, abusanj_feed, abusanj_feedc, abusanj_feedt, abusanj_fib, abusanj_fib_sf2, abusanj_fiblowmono, abusanj_fibmode, abusanj_fibreal, abusanj_fxbank, abusanj_gm, abusanj_hide, abusanj_hum, abusanj_intent, abusanj_irl_profile, abusanj_kbchrom, abusanj_layermode, abusanj_learn, abusanj_lh, abusanj_micmode, abusanj_midimap, abusanj_mpe, abusanj_mpe_hold, abusanj_mpe_midi, abusanj_mpe_mix, abusanj_mpe_r, abusanj_nat, abusanj_opt_, abusanj_owm, abusanj_owm_last, abusanj_owm_win, abusanj_padsize, abusanj_padvel, abusanj_patslot, abusanj_persist, abusanj_qnames, abusanj_schema, abusanj_sf, abusanj_sf0_lv, abusanj_sf1_lv, abusanj_sfzoff, abusanj_smauto, abusanj_smshape_by, abusanj_soft, abusanj_sr, abusanj_srm, abusanj_taste3, abusanj_taste_on, abusanj_tax, abusanj_tay, abusanj_timebpm, abusanj_tz, abusanj_v100fb, abusanj_v100nn, abusanj_v100sig, abusanj_v101_onboarded, abusanj_v101_t, abusanj_v104, abusanj_v106, abusanj_v107, abusanj_v108, abusanj_v109, abusanj_v111freeze, abusanj_v111frozen, abusanj_v113idle, abusanj_v114_v109, abusanj_v114_v111, abusanj_v114off, abusanj_v115_guardhold, abusanj_v115off, abusanj_v117, abusanj_v117_snap, abusanj_v118, abusanj_v118_sfmap, abusanj_v118_sfmeta, abusanj_v118off, abusanj_v121, abusanj_v121off, abusanj_v122off, abusanj_v134off, abusanj_v200off, abusanj_v201body, abusanj_v201bodyoff, abusanj_v201compoff, abusanj_v201dockoff, abusanj_v201off, abusanj_v201slide, abusanj_v201slideoff, abusanj_v201smpoff, abusanj_v201vox, abusanj_v201voxoff, abusanj_v215_r, abusanj_v215live, abusanj_v216mm, abusanj_v216off, abusanj_v216tpl, abusanj_v218, abusanj_v218off, abusanj_v219lib, abusanj_v219off, abusanj_v220off, abusanj_v220ov, abusanj_v221, abusanj_v221off, abusanj_v28, abusanj_v29, abusanj_v300auditoff, abusanj_v300benchoff, abusanj_v300brain, abusanj_v300bus, abusanj_v300busoff, abusanj_v300engUIoff, abusanj_v300engoff, abusanj_v300hitoff, abusanj_v300learnoff, abusanj_v300midi, abusanj_v300midioff, abusanj_v300migrateoff, abusanj_v300mod, abusanj_v300modoff, abusanj_v300pads, abusanj_v300padsoff, abusanj_v300wt, abusanj_v300wtoff, abusanj_v301off, abusanj_v301ss, abusanj_v302off, abusanj_v303off, abusanj_v306, abusanj_v306off, abusanj_v30Xoff, abusanj_v320lru_mb, abusanj_v320off, abusanj_v320on, abusanj_v330kit, abusanj_v330off, abusanj_v330on, abusanj_v330tap, abusanj_v330tapoff, abusanj_v331off, abusanj_v331on, abusanj_v340dat, abusanj_v340off, abusanj_v350off, abusanj_v350reset, abusanj_v370off, abusanj_v380off, abusanj_v390, abusanj_v390off, abusanj_v391off, abusanj_v392off, abusanj_v393off, abusanj_v394off, abusanj_v395off, abusanj_v397off, abusanj_v398off, abusanj_v399off, abusanj_v401off, abusanj_v471, abusanj_v473off, abusanj_v474off, abusanj_v475off, abusanj_v476, abusanj_v476off, abusanj_v478off, abusanj_v480off, abusanj_v481off, abusanj_v482au, abusanj_v482off, abusanj_v73amt, abusanj_v73auto, abusanj_v73bend, abusanj_v73chord, abusanj_v73glide, abusanj_v73split, abusanj_v75fixed, abusanj_v75gla, abusanj_v8, abusanj_v83_bandit, abusanj_v83_off, abusanj_v86_cut, abusanj_v86_keys, abusanj_v86_layer, abusanj_v86_lim, abusanj_v86_lv, abusanj_v86_mode, abusanj_v86_n, abusanj_v86_ro, abusanj_v86_sm, abusanj_v86_sus, abusanj_v95e, abusanj_v95fx, abusanj_v97a, abusanj_v98, abusanj_v98bm, abusanj_v98sm, abusanj_v98use, abusanj_v98va, abusanj_v99pa, abusanj_v99sm, abusanj_v99use, abusanj_wt, abusanj_wx_amt, abusanj_wx_mode, abusanj_wx_on, abusanj_wx_pwin, abusanj_x, abusanj_zawinuloff

"""Screen configs for tools/ui_export.py (M3). Paths come from reference/ui_tree.txt (tools/ui_probe.py).
action "" = part: rendered separately, visibility toggled by the game (states such as locked / build / buy)."""

CARD_HIDE = ["lightningCard_mc", "limitedCard_mc", "starterCard_mc", "limitedCard_mc_gray", "card_mc_decco",
             "ld_claim_mc", "ld_timer_tf", "flame_mc", "whiteSabre_mc", "starterPackUI_mc", "count_mc", "count_mc2",
             "count_mc3", "count_mc_decco", "strength_mc", "tierRating_mc", "doubleXP_mc", "lightning_mc",
             "blackmarket_tf", "daysLeft_tf", "label_tf_1", "highlightSelect", "buy_bt2", "discount_tf", "premium_tf",
             "limited_tf", "discount_mc", "flameRollover_mc", "levelInfo_tf"]

SCREENS = [
    {"id": "speech", "swf": "displays/dialogs/PU_Speech.swf", "root": "window_mc",
     "hide": ["center_mc"],
     "buttons": {"exit_bt": "continue", "scarlett_mc": ""},
     "slots": ["villain_mc/villainloader_mc"],
     "sample": {"generic_tf": "Our beautiful island! Destroyed! Commander, you must lead us back to glory!",
                "exit_bt/generic_tf": "Continue"}},
    {"id": "levelup", "swf": "displays/dialogs/PU_LevelUp.swf", "root": "levelup_mc",
     "hide": ["odd_mc"],
     "buttons": {"exit_bt": "close", "share_bt": "ok"},
     "templates": {"unlock": {"path": "even_mc/item_1", "instances": ["even_mc/item_2", "even_mc/item_3", "even_mc/item_4"],
                              "slots": ["icon"], "sample": {"itemName_tf": "Parliament"}}},
     "sample": {"congratulations_tf": "You've Reached Level 2!", "share_bt/generic_tf": "Share Rewards!",
                "cgItem_tf": "Terrific job on your empire's amazing growth! Share the news and rewards!",
                "canpurchase_tf": "Now Available:", "note_tf": "Only friends who play Empires & Allies will see this post."}},
    {"id": "store", "swf": "ZGame", "root": 984,
     "hide": [f"storeDialog_mc/tab{i}/{c}" for i in range(10) for c in ("tooltip_mc", "new_mc", "hit_mc", "selected_tf")],
     "buttons": {"storeDialog_mc/exit_bt": "close", "storeDialog_mc/selectionDialog_mc/arrowRt_bt": "next",
                 "storeDialog_mc/selectionDialog_mc/arrowLt_bt": "prev",
                 **{f"storeDialog_mc/tab{i}": f"tab{i}" for i in range(10)}},
     "slots": [f"storeDialog_mc/tab{i}/icon" for i in range(10)],
     "templates": {"card": {"path": "storeDialog_mc/selectionDialog_mc/card_mc_0",
                            "instances": [f"storeDialog_mc/selectionDialog_mc/card_mc_{i}" for i in range(1, 8)],
                            "hide": [f"itemCard_mc/{x}" for x in CARD_HIDE],
                            "buttons": {"itemCard_mc/build_bt": "build", "itemCard_mc/buy_bt": "buy",
                                        "itemCard_mc/green_bt": "purchase", "itemCard_mc/locked_mc": ""},
                            "slots": ["itemCard_mc/icon", "itemCard_mc/class_icon", "itemCard_mc/resourceIcon_mc_0",
                                      "itemCard_mc/resourceIcon_mc_1", "itemCard_mc/resourceIcon_mc_2"],
                            "sample": {"itemCard_mc/itemName_tf": "Barracks", "itemCard_mc/resource_tf_0": "200",
                                       "itemCard_mc/resource_tf_1": "20", "itemCard_mc/resource_tf_2": "",
                                       "itemCard_mc/label_tf_0": "", "itemCard_mc/cost_tf": "",
                                       "itemCard_mc/build_bt/generic_tf": "Build"}}},
     "sample": {"storeDialog_mc/title_mc": "Build"}},
    {"id": "units_contract", "swf": "displays/screens/PU_UnitsContract.swf", "root": "#1",
     "hide": ["elementZ_mc", "grid_mc/mask_mc", "grid_mc/anchor_mc"],
     "buttons": {"exit_bt": "close", "grid_mc/arrowLt_bt": "prev", "grid_mc/arrowRt_bt": "next"},
     "templates": {"card": {"symbol": 75, "anchors": ["grid_mc/origin_mc"],
                            "hide": ["sizer_mc", "limitedCard_mc", "doubleXP_mc", "upgrades_mc", "locked_mc_dominance",
                                     "detail_mc/anchor1_mc", "detail_mc/anchor2_mc", "tooltip", "discount_tf",
                                     "daysLeft_tf", "limited_tf", "highlightSelect_mc", "count_tf",
                                     "detail_mc/anchor3_mc", "detail_mc/secondAbility_tf"],
                            "buttons": {"build_bt": "select", "emp_bt": "buy", "unlock_bt": "unlock", "locked_mc": ""},
                            "slots": ["icon", "detail_mc/classIcon", "detail_mc/resourceIcon0", "detail_mc/resourceIcon1",
                                      "detail_mc/resourceIcon2", "detail_mc/against_mc/against0",
                                      "detail_mc/against_mc/against1", "detail_mc/against_mc/against2"],
                            "sample": {"itemName_tf": "Cadet Soldiers", "level_tf": "", "strength_mc/strength_tf": "30",
                                       "tierRating_mc/tier_tf": "1",
                                       "detail_mc/resource0_tf": "100", "detail_mc/resource1_tf": "",
                                       "detail_mc/resource2_tf": "", "detail_mc/duration_tf": "3 mins",
                                       "build_bt/generic_tf": "Select", "detail_mc/class_tf": "Class:",
                                       "detail_mc/against_tf": "Great Against"}}},
     "sample": {"title_tf": "Barracks", "subtitle_tf": "The Barracks provides access to land-based military units such as Soldiers, Artillery and Tanks."}},
]

from ui_screens_more import MORE_SCREENS  # noqa: E402

SCREENS += MORE_SCREENS

# tap action bar over a building ("Clearing" / "Pouring" / "Finishing"): DynamicProgressBarClip, the
# bar fill is a part so the game can grow its width over the state's clientDuration (BehaviorState)
SCREENS.append({"id": "action_bar", "swf": "ZGame", "root": 1824, "hide": ["icon_mc"],
                "buttons": {"bar": ""}, "sample": {"label_tf": "Clearing"}})

# tutorial narrator bar (zgame.assets.ui.TutorialPopup, NarratorUIItem): parts so the game can flip it
# left/right like NarratorUIItem.FlipHorizontal
SCREENS.append({"id": "narrator", "swf": "ZGame", "root": 751,
                "buttons": {"ring_mc": "", "scarlettContainer_mc": "", "speechBubble_mc": ""},
                "sample": {"text_mc/generic_tf": "General Scarlett reporting for duty. Let's start by building a new Barracks."}})

# home invasion marker (PVPOccupationMarkerHomeComponent -> Pvp_PicksAndMisc.swf invaderPick_menu_mc,
# PortraitSlidePickPVP): portrait bubble + card that slides out with Attack / Ask For Help
SCREENS.append({"id": "invader_pick", "swf": "displays/screens/Pvp_PicksAndMisc.swf", "root": 326,
                "hide": ["card_mc/missionTab_mc", "card_mc/green_btn_1", "bubble/deploy_btn", "bubble/pickGlow",
                         "bubble/bulletHoles_mc", "bubble/player/mindControlSwirl_mc", "bubble/bubble_mc"],
                "buttons": {"card_mc/menuFrame": "", "card_mc/green_btn_0": "attack", "card_mc/orange_btn": "help",
                            "bubble": "portrait"},
                "slots": ["bubble/player/portrait_mc", "bubble/action_icon"],
                "sample": {"card_mc/title_tf": "The Enemy", "card_mc/title01_tf": "has invaded!", "card_mc/title02_tf": "",
                           "bubble/generic_tf": "The Enemy", "card_mc/green_btn_0/generic_tf": "Attack",
                           "card_mc/orange_btn/generic_tf": "Ask For Help"}})

# pre-battle (PreBattleUI over BattleSetupHudOverlay.swf): bottom bars of BattleSetupFlow, the battlefield slot
# diamonds (PlacementUnitCard) and the ally lineup ("0/1 Ally", AllySlot cards)
_BS = "displays/screens/BattleSetupHudOverlay.swf"
_ARROWS = {"grid_mc/arrowLt_bt": "first", "grid_mc/arrowRt_bt": "last",
           "grid_mc/arrowLtSingle_bt": "prev", "grid_mc/arrowRtSingle_bt": "next_page"}
SCREENS.append({"id": "prebattle_units", "swf": _BS, "root": 287, "modal": False,
                "hide": ["dominanceStats_mc", "innerFrameDominance_mc", "titanFightFrame_mc", "dominanceFrame_mc",
                         "save_bt", "help_mc", "force_mc", "dominanceTitle_tf", "dominanceCancel_bt",
                         "grid_mc/warning_tf", "grid_mc/mask_mc"],
                "buttons": {"fight_bt": "fight", "back_bt": "back", "buy_bt": "buy", "cancel_bt": "close", **_ARROWS},
                "templates": {"card": {"symbol": 103, "anchors": ["grid_mc/anchor_mc"],
                                       "hide": ["card_mc/cloned_mc", "card_mc/highlightSelect_mc", "card_mc/remove_bt", "card_mc/sizer_mc",
                                                "card_mc/unitCard_mc/tierRating_mc"],
                                       "buttons": {"card_mc/add_bt": "add"},
                                       "slots": ["card_mc/unitCard_mc/icon", "card_mc/unitCard_mc/class_icon"],
                                       "sample": {"card_mc/unitCard_mc/itemName_tf": "Cannon Artillery",
                                                  "card_mc/unitCard_mc/unitNum_tf": "3",
                                                  "card_mc/unitCard_mc/strengthValue_tf": "40",
                                                  "card_mc/add_bt/generic_tf": "Add"}}},
                "sample": {"title_tf": "Available Units", "fight_bt/generic_tf": "Fight!", "back_bt/generic_tf": "Back",
                           "buy_bt/generic_tf": "Buy Units"}})
SCREENS.append({"id": "prebattle_allies", "swf": _BS, "root": 261, "modal": False,
                "hide": ["grid_mc/mask_mc", "revive_bt"],
                "buttons": {"next_bt": "next", "cancel_bt": "close", "grid_mc/inviteCard_mc": "invite", **_ARROWS},
                "templates": {"card": {"symbol": 79, "anchors": ["grid_mc/anchor_mc"],
                                       "hide": ["card_mc/timer_mc", "card_mc/timer_tf", "card_mc/highlightSelect_mc", "card_mc/sizer_mc"],
                                       "buttons": {"card_mc/playerCard_mc/add_bt": "select", "card_mc/selected_mc": ""},
                                       "slots": ["card_mc/playerCard_mc/icon"],
                                       "sample": {"card_mc/playerCard_mc/name_tf": "Steele",
                                                  "card_mc/playerCard_mc/level_tf": "6",
                                                  "card_mc/playerCard_mc/add_bt/generic_tf": "Select"}}},
                "sample": {"title_tf": "Available Allies", "next_bt/generic_tf": "Next"}})
SCREENS.append({"id": "placement_slot", "swf": _BS, "root": 134, "modal": False,
                "hide": ["strength_mc"],
                "buttons": {"grid_mc": "", "card_mc/remove_bt": "remove"},
                "sample": {"grid_mc/SelectUnitInd/generic_tf": "Add Unit Below"}})
SCREENS.append({"id": "ally_lineup", "swf": _BS, "root": 201, "modal": False,
                "hide": ["cards_mc/slot1", "cards_mc/slot2", "cards_mc/slot3", "cards_mc/slot4",
                         "cards_mc/slot0/remove_bt", "cards_mc/slot0/heart_icon", "cards_mc/slot0/allyIcon/icon",
                         "cards_mc/slot0/sizer_mc"],
                "buttons": {"cards_mc/slot0": ""},
                "slots": [],
                "sample": {"title_tf": "0/1 Ally", "cards_mc/slot0/name_tf": "", "cards_mc/slot0/fill_tf": "Available"}})

# campaign island popup (BattleSelectPopup, mastery variant PU_battleSelect2.swf; video 18:24 / 19:46).
# page buttons / title frame / battle status / tokens are gotoAndStop state clips (frames exported as states)
_PAGES = [f"pageButtons/odd/page{i}" for i in range(1, 10)]
SCREENS.append({"id": "battle_select", "swf": "displays/dialogs/PU_battleSelect2.swf", "root": "battle_select_mc",
                "hide": ["pageButtons/even", "rank_mc/icon", "battleStatus_mc",
                         "enemyUnits/even", "playerUnits/even", "progress_tf", "battleNum_tf", "rank_mc"],
                "buttons": {"exit_bt": "close", "orangeButton": "fight", "arrowLt_bt": "prev", "arrowRt_bt": "next",
                            "title_frame_mc": "", "token_mc1": "", "token_mc2": "", "token_mc3": "",
                            "theater_dialog/theater_info/theaterCard0_mc/img_land_mc": "",
                            "theater_dialog/theater_info/theaterCard0_mc/img_air_mc": "",
                            "theater_dialog/theater_info/theaterCard0_mc/img_sea_mc": "",
                            "theater_dialog/theater_info/theaterCard1_mc/img_land_mc": "",
                            "theater_dialog/theater_info/theaterCard1_mc/img_air_mc": "",
                            "theater_dialog/theater_info/theaterCard1_mc/img_sea_mc": "",
                            "theater_dialog/theater_info/#19": "", "theater_dialog/theater_info/#22": "",
                            **{p: "page" for p in _PAGES}},
                "states": {"title_frame_mc": [1, 2, 3, 4, 5], "token_mc1": [2], "token_mc2": [2], "token_mc3": [2],
                           **{p: [1, 2, 4, 5, 7, 8, 10, 11, 13, 14] for p in _PAGES}},
                "slots": ["clipAnchor_mc"] + [f"{s}/odd/unit_icon{i}" for s in ("enemyUnits", "playerUnits") for i in range(5)]
                         + [f"{p}/icon" for p in _PAGES],
                "sample": {"title0_tf": "Cape Pleasant I", "battleName_tf": "First Salvo", "name_tf": "Captain Krunsch",
                           "orangeButton/generic_tf": "Fight Now!", "enemyUnits_tf": "",
                           "theater_dialog/theater_info/vs_tf": "vs",
                           "theater_dialog/theater_info/theaterCard0_mc/theater_tf": "Land",
                           "theater_dialog/theater_info/theaterCard1_mc/theater_tf": "Air",
                           **{f"{p}/generic_tf": str(i + 1) for i, p in enumerate(_PAGES)}}})

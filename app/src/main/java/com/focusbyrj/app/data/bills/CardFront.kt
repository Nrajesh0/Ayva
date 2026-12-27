package com.focusbyrj.app.data.bills

import androidx.annotation.DrawableRes
import com.focusbyrj.app.R

@DrawableRes
internal fun CardArt.front(): Int? = when (id) {
    "axis_ace" -> R.drawable.bills_front_axis_ace
    "axis_airtel" -> R.drawable.bills_front_axis_airtel
    "axis_atlas" -> R.drawable.bills_front_axis_atlas
    "axis_flipkart" -> R.drawable.bills_front_axis_flipkart
    "axis_magnus" -> R.drawable.bills_front_axis_magnus
    "axis_neo" -> R.drawable.bills_front_axis_neo
    "axis_privilege" -> R.drawable.bills_front_axis_privilege
    "axis_reserve" -> R.drawable.bills_front_axis_reserve
    "axis_select" -> R.drawable.bills_front_axis_select
    "icici_coral" -> R.drawable.bills_front_icici_coral
    "icici_emeralde" -> R.drawable.bills_front_icici_emeralde
    "icici_hpcl" -> R.drawable.bills_front_icici_hpcl
    "icici_mmt" -> R.drawable.bills_front_icici_mmt
    "icici_platinum" -> R.drawable.bills_front_icici_platinum
    "icici_rubyx" -> R.drawable.bills_front_icici_rubyx
    "icici_amazon" -> R.drawable.bills_front_icici_amazon
    "icici_times_black" -> R.drawable.bills_front_icici_times_black
    "icici_sapphiro" -> R.drawable.bills_front_icici_sapphiro
    "idfc_millennia" -> R.drawable.bills_front_idfc_millennia
    "idfc_select" -> R.drawable.bills_front_idfc_select
    "idfc_wealth" -> R.drawable.bills_front_idfc_wealth
    "amex_gold" -> R.drawable.bills_front_amex_gold
    "amex_mrcc" -> R.drawable.bills_front_amex_mrcc
    "amex_platinum_charge" -> R.drawable.bills_front_amex_platinum_charge
    "amex_platinum_reserve" -> R.drawable.bills_front_amex_platinum_reserve
    "amex_plat_travel" -> R.drawable.bills_front_amex_plat_travel
    "amex_smartearn" -> R.drawable.bills_front_amex_smartearn
    "indusind_avios" -> R.drawable.bills_front_indusind_avios
    "indusind_tiger" -> R.drawable.bills_front_indusind_tiger
    "indusind_eazydiner_platinum" -> R.drawable.bills_front_indusind_eazydiner_platinum
    "indusind_pinnacle" -> R.drawable.bills_front_indusind_pinnacle
    "indusind_platinum_rupay" -> R.drawable.bills_front_indusind_platinum_rupay
    "indusind_legend" -> R.drawable.bills_front_indusind_legend
    "indusind_platinum_visa" -> R.drawable.bills_front_indusind_platinum_visa
    "indusind_platinum_aura_edge" -> R.drawable.bills_front_indusind_platinum_aura_edge
    "indusind_poonawalla_fincorp" -> R.drawable.bills_front_indusind_poonawalla_fincorp
    "indusind_samman" -> R.drawable.bills_front_indusind_samman
    "indusind_solitaire" -> R.drawable.bills_front_indusind_solitaire
    "indusind_celesta" -> R.drawable.bills_front_indusind_celesta
    "indusind_club_vistara_explorer" -> R.drawable.bills_front_indusind_club_vistara_explorer
    "indusind_crest" -> R.drawable.bills_front_indusind_crest
    "indusind_duo" -> R.drawable.bills_front_indusind_duo
    "indusind_epay" -> R.drawable.bills_front_indusind_epay
    "indusind_iconia_visa" -> R.drawable.bills_front_indusind_iconia_visa
    "indusind_iconia_amex" -> R.drawable.bills_front_indusind_iconia_amex
    "indusind_indulge" -> R.drawable.bills_front_indusind_indulge
    "indusind_intermiles_voyage_amex" -> R.drawable.bills_front_indusind_intermiles_voyage_amex
    "indusind_intermiles_odyssey_visa" -> R.drawable.bills_front_indusind_intermiles_odyssey_visa
    "indusind_intermiles_voyage_visa" -> R.drawable.bills_front_indusind_intermiles_voyage_visa
    "indusind_nexxt" -> R.drawable.bills_front_indusind_nexxt
    "indusind_pioneer_legacy" -> R.drawable.bills_front_indusind_pioneer_legacy
    "indusind_platinum_aura" -> R.drawable.bills_front_indusind_platinum_aura
    "indusind_platinum_select" -> R.drawable.bills_front_indusind_platinum_select
    "indusind_signature" -> R.drawable.bills_front_indusind_signature
    "indusind_eazydiner" -> R.drawable.bills_front_indusind_eazydiner
    else -> null
}

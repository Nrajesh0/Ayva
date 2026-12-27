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
    else -> null
}

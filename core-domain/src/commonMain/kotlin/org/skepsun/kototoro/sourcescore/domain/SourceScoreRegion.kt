package org.skepsun.kototoro.sourcescore.domain

/**
 * Where the reader's network most likely is, since a site can be fine in one region and blocked in another. Guessed
 * from the system time zone and never from an address; the reader may choose another. Names are the service's.
 */
enum class SourceScoreRegion {
    /** All regions together; only ever asked for, never reported. */
    GLOBAL,
    CN,
    APAC,
    SOUTH_ASIA,
    MENA,
    AFRICA,
    EU,
    NA,
    LATAM,
    OTHER,
    ;

    /** The wire region for an upload body: [GLOBAL] is only ever asked for, never reported. */
    fun forUpload(): SourceScoreRegion = if (this == GLOBAL) OTHER else this

    companion object {

        fun of(name: String?): SourceScoreRegion? = entries.firstOrNull { it.name == name }

        /** From an IANA zone id such as `Asia/Shanghai`; [OTHER] when the zone names no place. */
        fun ofTimeZone(zoneId: String): SourceScoreRegion = ZONES[zoneId] ?: when (zoneId.substringBefore('/', "")) {
            "Asia", "Australia", "Pacific" -> APAC
            "Europe", "Arctic" -> EU
            "Africa" -> AFRICA
            "US", "Canada" -> NA
            "America" -> if (zoneId.split('/')[1] in NORTH_AMERICA) NA else LATAM
            "Brazil", "Chile", "Mexico" -> LATAM
            else -> OTHER
        }

        private fun zones(region: SourceScoreRegion, prefix: String, names: String) =
            names.split(' ').map { prefix + it to region }

        /** Zones their continent would place wrongly, and old names without one. */
        private val ZONES: Map<String, SourceScoreRegion> = listOf(
            zones(CN, "Asia/", "Shanghai Urumqi Chongqing Chungking Harbin Kashgar"),
            zones(CN, "", "PRC"),
            zones(SOUTH_ASIA, "Asia/", "Kolkata Calcutta Karachi Dhaka Dacca Colombo Kathmandu Katmandu Thimphu Thimbu Kabul"),
            zones(SOUTH_ASIA, "Indian/", "Maldives"),
            zones(MENA, "Asia/", "Dubai Muscat Riyadh Qatar Bahrain Kuwait Baghdad Tehran Damascus Beirut Amman Jerusalem " +
                "Tel_Aviv Gaza Hebron Aden"),
            zones(MENA, "Africa/", "Cairo Tripoli Tunis Algiers Casablanca El_Aaiun"),
            zones(MENA, "", "Egypt Iran Israel Libya"),
            // Russia is one network on both sides of the Urals.
            zones(EU, "Asia/", "Yekaterinburg Omsk Novosibirsk Barnaul Tomsk Novokuznetsk Krasnoyarsk Irkutsk Chita Yakutsk " +
                "Khandyga Vladivostok Ust-Nera Magadan Sakhalin Srednekolymsk Kamchatka Anadyr"),
            zones(EU, "Asia/", "Nicosia Famagusta Istanbul"),
            zones(EU, "Atlantic/", "Reykjavik Canary Madeira Azores Faroe Faeroe Jan_Mayen"),
            zones(EU, "", "Eire GB GB-Eire Iceland Poland Portugal Turkey W-SU"),
            zones(AFRICA, "Atlantic/", "Cape_Verde St_Helena"),
            zones(AFRICA, "Indian/", "Antananarivo Comoro Mauritius Mayotte Reunion Mahe"),
            zones(APAC, "Indian/", "Christmas Cocos"),
            zones(APAC, "", "Hongkong Japan NZ ROC ROK Singapore"),
            zones(NA, "Atlantic/", "Bermuda"),
            zones(NA, "Pacific/", "Honolulu Johnston"),
            zones(LATAM, "Atlantic/", "Stanley"),
            zones(LATAM, "Pacific/", "Easter Galapagos"),
            zones(LATAM, "", "Cuba Jamaica"),
        ).flatten().toMap()

        /** The United States, Canada and Greenland; the rest of `America/` is Latin America. */
        private val NORTH_AMERICA = (
            "New_York Detroit Chicago Denver Boise Phoenix Los_Angeles Anchorage Juneau Sitka Nome Adak Atka Metlakatla " +
                "Yakutat Menominee Indiana Indianapolis Fort_Wayne Knox_IN Kentucky Louisville North_Dakota Shiprock " +
                "Toronto Montreal Vancouver Edmonton Winnipeg Regina Halifax St_Johns Moncton Glace_Bay Goose_Bay " +
                "Blanc-Sablon Atikokan Coral_Harbour Creston Dawson Dawson_Creek Fort_Nelson Cambridge_Bay Inuvik Iqaluit " +
                "Nipigon Pangnirtung Rainy_River Rankin_Inlet Resolute Swift_Current Thunder_Bay Whitehorse Yellowknife " +
                "Nuuk Godthab Danmarkshavn Scoresbysund Thule Miquelon"
            ).split(' ').toSet()
    }
}

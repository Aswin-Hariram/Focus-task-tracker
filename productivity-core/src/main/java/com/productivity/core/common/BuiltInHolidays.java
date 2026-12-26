package com.productivity.core.common;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class BuiltInHolidays {
    // Tamil Nadu state office holidays: G.O. 708 (2026), G.O. 613 (2027),
    // plus the statewide assembly election on 2026-04-23. April 1 is bank-only.
    public static final Map<LocalDate, String> NAMES = """
            2026-01-01 New Year's Day
            2026-01-15 Pongal
            2026-01-16 Thiruvalluvar Day
            2026-01-17 Uzhavar Thirunal
            2026-01-26 Republic Day
            2026-02-01 Thai Poosam
            2026-03-19 Telugu New Year's Day
            2026-03-21 Ramzan (Eid al-Fitr)
            2026-03-31 Mahaveer Jayanthi
            2026-04-03 Good Friday
            2026-04-14 Tamil New Year's Day and Ambedkar Jayanti
            2026-04-23 Tamil Nadu Assembly Election
            2026-05-01 May Day
            2026-05-28 Bakrid (Eid al-Adha)
            2026-06-26 Muharram
            2026-08-15 Independence Day
            2026-08-26 Milad-un-Nabi
            2026-09-04 Krishna Jayanthi
            2026-09-14 Vinayakar Chathurthi
            2026-10-02 Gandhi Jayanti
            2026-10-19 Ayutha Pooja
            2026-10-20 Vijaya Dasami
            2026-11-08 Deepavali
            2026-12-25 Christmas
            2027-01-01 New Year's Day
            2027-01-15 Pongal
            2027-01-16 Thiruvalluvar Day
            2027-01-17 Uzhavar Thirunal
            2027-01-22 Thai Poosam
            2027-01-26 Republic Day
            2027-03-10 Ramzan (Eid al-Fitr)
            2027-03-26 Good Friday
            2027-04-07 Telugu New Year's Day
            2027-04-14 Tamil New Year's Day and Ambedkar Jayanti
            2027-04-19 Mahaveer Jayanthi
            2027-05-01 May Day
            2027-05-17 Bakrid (Eid al-Adha)
            2027-06-15 Muharram
            2027-08-15 Independence Day and Milad-un-Nabi
            2027-08-25 Krishna Jayanthi
            2027-09-04 Vinayakar Chathurthi
            2027-10-02 Gandhi Jayanti
            2027-10-08 Ayutha Pooja
            2027-10-09 Vijaya Dasami
            2027-10-28 Deepavali
            2027-12-25 Christmas
            """.lines()
            .map(line -> line.split(" ", 2))
            .collect(Collectors.toUnmodifiableMap(parts -> LocalDate.parse(parts[0]), parts -> parts[1]));

    public static final Set<LocalDate> DATES = NAMES.keySet();
    public static final String ISO_DATES = DATES.stream().sorted()
            .map(LocalDate::toString).collect(Collectors.joining(" "));

    private BuiltInHolidays() {
    }
}

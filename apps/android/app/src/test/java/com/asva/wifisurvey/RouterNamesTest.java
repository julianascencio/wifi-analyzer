package com.asva.wifisurvey;

import static org.junit.Assert.*;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/** Offline examples using only synthetic device labels and reserved documentation IPs. */
public class RouterNamesTest {
    private static final String A = "192.0.2.10", B = "192.0.2.11";
    private static final String MAC = "02:00:00:00:00:ac";
    private static Map<String,String> names(String text) {
        return RouterNames.match(text, Set.of(A, B));
    }

    @Test public void extractsNamesFromSpanishTabsByColumnOnly() {
        String table = "\uFEFFEstado\tDirección IP\tFabricante\tNombre del dispositivo\tDirección MAC\r\n"
            + "Conectado\t" + A + "\tEmpresa\tTelevisión salón 2\t" + MAC + "\r\n"
            + "Conectado\t" + B + "\tEmpresa\t\t" + MAC + "\r\n"
            + "Conectado\t192.0.2.100\tEmpresa\tOtro\t" + MAC;
        assertEquals(Map.of(A, "Televisión salón 2"), names(table));
    }

    @Test public void preservesCsvAndRejectsBrokenColumns() {
        assertEquals(Map.of(A, "Office, West"), names("IP Address,Host Name,MAC\n"
            + A + ",\"Office, West\"," + MAC + "\n"
            + B + ",Office, East," + MAC + "\n"
            + B + ",\"Missing quote," + MAC));
        assertEquals(Map.of(B, "Printer"), names("Host_name;IP_address;Status\nPrinter;" + B + ";Online"));
        assertTrue(names("Host Name,IPv4,Device Name\nPhone," + B + ",TV").isEmpty());
        assertTrue(names("MAC\tIP\tVendor\n" + MAC + "\t" + B + "\tCompany").isEmpty());
    }

    @Test public void handlesLabeledCardsInEitherOrderAndSeparateValues() {
        String table = "Nombre del dispositivo\nCámara de prueba\nEstado\nConectado\nIP\n" + A
            + "\n\nIP Address: " + B + "\nMAC Address: " + MAC + "\nHost Name: Tablet";
        assertEquals(Map.of(A, "Cámara de prueba", B, "Tablet"), names(table));
        assertEquals(Map.of(A, "Office"), names("Device name\tOffice\nMAC\t" + MAC + "\nIPv4 address\t" + A));
    }

    @Test public void acceptsCommonDnsmasqAndUnlabeledText() {
        assertEquals(Map.of(B, "kitchen-tv"), names("1780686600 " + MAC + " " + B + " kitchen-tv 01:" + MAC
            + "\n0 " + MAC + " " + A + " * *"));
        assertEquals(Map.of(A, "Hall speaker", B, "Media Room 2"), names(
            "1 Hall speaker " + MAC + " " + A + " Online\n" + B + "    Media Room 2    Ethernet"));
        assertEquals(Map.of(A, "TV"), names("Name   IPv4   Status\nTV     " + A + "  Connected"));
    }

    @Test public void handlesLabeledCellsButRejectsVendorOnlyAndMixedRows() {
        assertEquals(Map.of(B, "Altavoz del salón"), names(
            "Nombre del dispositivo: Altavoz del salón\tIP: " + B + "\tEstado: Conectado"));
        assertTrue(names("Unknown\t" + A + "\tCompany").isEmpty());
        assertTrue(names("\t" + A + "\tCompany").isEmpty());
        assertTrue(names("IP\tFabricante\n" + A + "\tCompany").isEmpty());
        assertTrue(names("1780686600 " + MAC + " " + A + " Office invalid:id").isEmpty());
        assertEquals(Map.of(A, "Office Kitchen"), names("1 " + MAC + " " + A + " Office Kitchen"));
        assertTrue(names("Wi-Fi 5 GHz\t" + A).isEmpty());
    }

    @Test public void acceptsOnlyExactObservedIpsAndSuppressesConflicts() {
        String table = "IP,Name\n" + A + ",First\n" + B + ",West\n" + A + ",Second\n" + A + ",First\n" + B
            + ",WEST\n192.0.2.110,Wrong\n";
        assertEquals(Map.of(B, "West"), names(table));
        for (String invalid : new String[]{"192.0.2.100", A + ":80", A + "/24", "host-" + A, A + ".local",
                B + " " + A, "https://" + A}) {
            assertTrue(invalid, names("Test " + invalid).isEmpty());
        }
    }

    @Test public void rejectsGenericNamesStatusAddressesAndMetadata() {
        for (String label : new String[]{"", "-", "Unknown", "n/a", "Device 1", "Unnamed device", "no name",
                "Desconocido", "Sin nombre", "Inactivo", "Connected", "Wi-Fi", "DHCP", "IP", "Hostname",
                "100Mbps", "12:45:00", MAC, "0200000000ac", "0200.0000.00ac", "192.0.2.91",
                "fe80::1", "Spoof\u202elabel", "=COMMAND", "x".repeat(81)}) {
            assertTrue(label, names("Name\tIP Address\n" + label + "\t" + A).isEmpty());
        }
    }

    @Test public void neverJoinsSeparateRowsAndNeverPicksBetweenDistinctNames() {
        assertTrue(names("Unknown\n" + A + "\nOffice\n" + B).isEmpty());
        assertTrue(names("Name: Office\n\nIP: " + A).isEmpty());
        assertTrue(names("Name: Office\nOther text\nIP: " + A).isEmpty());
        assertTrue(names("Office " + A + " Living room").isEmpty());
        assertTrue(names("Phone | " + MAC + " | " + A + " | Company").isEmpty());
        assertTrue(names("Name\tIP\tGateway\nOffice\t" + A + "\t192.0.2.1").isEmpty());
    }

    @Test public void boundsInputAndIgnoresMissingScopes() {
        assertTrue(names(null).isEmpty());
        assertTrue(names("Office " + A + "\n" + " ".repeat(RouterNames.MAX_CHARS)).isEmpty());
        assertTrue(RouterNames.match("Office " + A, Set.of()).isEmpty());
        assertTrue(RouterNames.match("Office " + A, null).isEmpty());
    }
}

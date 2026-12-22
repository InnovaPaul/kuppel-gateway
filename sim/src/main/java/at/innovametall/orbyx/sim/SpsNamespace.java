package at.innovametall.orbyx.sim;

import at.innovametall.orbyx.plc.VariablenTyp;

import org.eclipse.milo.opcua.sdk.core.AccessLevel;
import org.eclipse.milo.opcua.sdk.core.Reference;
import org.eclipse.milo.opcua.sdk.server.ManagedNamespaceWithLifecycle;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.nodes.UaFolderNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.QualifiedName;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Adressraum des Simulators: die DB-Variablen mit genau den NodeIds aus {@code gateway.yaml}
 * (Ordner {@code DB_Ascom/<Struktur>/<Variable>}) und ein Ordner {@code Simulator} mit Störungsschaltern.
 *
 * <p>{@code IN_*}-Variablen sind für Clients les- und schreibbar, alle anderen nur lesbar.
 */
final class SpsNamespace extends ManagedNamespaceWithLifecycle {

    /** Namespace-URI wie bei einer S7-1500 (dort Index 3). */
    static final String NAMESPACE_URI = "http://www.siemens.com/simatic-s7-opcua";

    private static final Logger LOG = LoggerFactory.getLogger(SpsNamespace.class);

    private final Map<String, Map<String, String>> nodeIds;
    private final Prozessabbild abbild;
    private final Map<String, UaVariableNode> variablen = new LinkedHashMap<>();
    private final Map<Stoerung, UaVariableNode> stoerungsSchalter = new EnumMap<>(Stoerung.class);

    SpsNamespace(OpcUaServer server, Map<String, Map<String, String>> nodeIds, Prozessabbild abbild) {
        super(server, NAMESPACE_URI);
        this.nodeIds = nodeIds;
        this.abbild = abbild;
        getLifecycleManager().addStartupTask(this::knotenAnlegen);
    }

    private void knotenAnlegen() {
        // DB-Ordner: Name aus dem ersten NodeId-Bezeichner ableiten, z. B. "DB_Ascom" aus "DB_Ascom"."IN_Steuerung"."x"
        String ersteId = nodeIds.values().iterator().next().values().iterator().next();
        String dbTeil = bezeichner(NodeId.parse(ersteId)).split("\\.", 2)[0];
        UaFolderNode dbOrdner = ordner(new NodeId(getNamespaceIndex(), dbTeil), ohneAnfuehrung(dbTeil));
        dbOrdner.addReference(new Reference(dbOrdner.getNodeId(), NodeIds.Organizes,
                NodeIds.ObjectsFolder.expanded(), false));

        nodeIds.forEach((struktur, vars) -> {
            UaFolderNode strukturOrdner = ordner(
                    new NodeId(getNamespaceIndex(), dbTeil + ".\"" + struktur + "\""), struktur);
            dbOrdner.addOrganizes(strukturOrdner);
            boolean schreibbar = struktur.startsWith("IN_");
            vars.forEach((variable, nodeIdText) -> {
                String schluessel = Prozessabbild.schluessel(struktur, variable);
                VariablenTyp typ = VariablenTyp.ausName(variable);
                abbild.anlegen(schluessel, typ);
                UaVariableNode knoten = variable(NodeId.parse(nodeIdText), variable, typ.dataType(),
                        schreibbar ? AccessLevel.READ_WRITE : AccessLevel.READ_ONLY, typ.nullwert());
                strukturOrdner.addOrganizes(knoten);
                variablen.put(schluessel, knoten);
            });
        });

        UaFolderNode simOrdner = ordner(new NodeId(getNamespaceIndex(), "Simulator"), "Simulator");
        simOrdner.addReference(new Reference(simOrdner.getNodeId(), NodeIds.Organizes,
                NodeIds.ObjectsFolder.expanded(), false));
        for (Stoerung st : Stoerung.values()) {
            UaVariableNode knoten = variable(new NodeId(getNamespaceIndex(), "Simulator." + st.knotenName()),
                    st.knotenName(), NodeIds.Boolean, AccessLevel.READ_WRITE, false);
            simOrdner.addOrganizes(knoten);
            stoerungsSchalter.put(st, knoten);
        }
        LOG.info("{} DB-Variablen und {} Störungsschalter angelegt (Namespace-Index {})",
                variablen.size(), stoerungsSchalter.size(), getNamespaceIndex());
    }

    /** Übernimmt die Werte der {@code IN_*}-Variablen (von Clients geschrieben) ins Prozessabbild. */
    void lesen() {
        variablen.forEach((schluessel, knoten) -> {
            if (!schluessel.startsWith("IN_")) return;
            Object neu = wert(knoten);
            Object alt = abbild.roh(schluessel);
            if (neu != null && !Objects.equals(abbild.typ(schluessel).wandeln(neu), alt)) {
                LOG.info("Client schreibt {} = {}", schluessel, neu);
                abbild.uebernehmen(schluessel, neu);
            }
        });
    }

    /** Schreibt die vom Modell geänderten Werte in die OPC-UA-Knoten. */
    void schreiben() {
        for (String schluessel : abbild.geaenderteAbholen()) {
            UaVariableNode knoten = variablen.get(schluessel);
            if (knoten != null) {
                knoten.setValue(new DataValue(new Variant(abbild.roh(schluessel))));
            }
        }
    }

    /** Aktuell gesetzte Störungsschalter. */
    Set<Stoerung> stoerungen() {
        Set<Stoerung> aktiv = EnumSet.noneOf(Stoerung.class);
        stoerungsSchalter.forEach((st, knoten) -> {
            if (Boolean.TRUE.equals(wert(knoten))) aktiv.add(st);
        });
        return aktiv;
    }

    /** Setzt einen Störungsschalter direkt (Tests, Konsole). */
    void stoerungSetzen(Stoerung stoerung, boolean aktiv) {
        UaVariableNode knoten = stoerungsSchalter.get(stoerung);
        if (knoten != null) {
            knoten.setValue(new DataValue(new Variant(aktiv)));
        }
    }

    // ---- Hilfen --------------------------------------------------------------------------------------

    private UaFolderNode ordner(NodeId id, String name) {
        UaFolderNode ordner = new UaFolderNode(getNodeContext(), id,
                new QualifiedName(getNamespaceIndex(), name), LocalizedText.english(name));
        getNodeManager().addNode(ordner);
        return ordner;
    }

    private UaVariableNode variable(NodeId id, String name, NodeId dataType, Set<AccessLevel> zugriff, Object start) {
        UaVariableNode knoten = new UaVariableNode.UaVariableNodeBuilder(getNodeContext())
                .setNodeId(id)
                .setAccessLevel(zugriff)
                .setUserAccessLevel(zugriff)
                .setBrowseName(new QualifiedName(getNamespaceIndex(), name))
                .setDisplayName(LocalizedText.english(name))
                .setDataType(dataType)
                .setTypeDefinition(NodeIds.BaseDataVariableType)
                .build();
        knoten.setValue(new DataValue(new Variant(start)));
        getNodeManager().addNode(knoten);
        return knoten;
    }

    private static Object wert(UaVariableNode knoten) {
        DataValue dv = knoten.getValue();
        return dv == null || dv.getValue() == null ? null : dv.getValue().getValue();
    }

    private static String bezeichner(NodeId id) {
        return String.valueOf(id.getIdentifier());
    }

    private static String ohneAnfuehrung(String text) {
        return text.replace("\"", "");
    }
}

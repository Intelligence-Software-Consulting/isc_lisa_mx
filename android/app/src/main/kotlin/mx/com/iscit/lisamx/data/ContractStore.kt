package mx.com.iscit.lisamx.data

import android.content.Context
import mx.com.iscit.lisamx.core.contract.ContractException
import mx.com.iscit.lisamx.core.contract.LabelSet
import mx.com.iscit.lisamx.core.contract.ModelContract
import mx.com.iscit.lisamx.core.framing.FramingGuidance

/** Contratos versionados empaquetados (los mismos JSON de `contracts/` que usa iOS). */
class ContractStore(val model: ModelContract, val labels: LabelSet, val framing: FramingGuidance) {
    companion object {
        /** Un contrato roto es un error de empaquetado: la app no puede seguir. */
        fun load(context: Context): ContractStore {
            fun read(name: String) = context.assets.open("contracts/$name").use { it.readBytes().decodeToString() }
            val model = ModelContract.load(read("model_contract.v1.json")).also { it.validate() }
            val labels = LabelSet.load(read("labels.v1.json"))
            if (labels.count != model.labels.count) throw ContractException("el número de etiquetas no coincide con el modelo")
            val framing = FramingGuidance.load(read("framing_guidance.v1.json"))
            return ContractStore(model, labels, framing)
        }
    }
}

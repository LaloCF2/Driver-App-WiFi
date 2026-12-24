package com.lalocf.wifidriver.ui

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.lalocf.wifidriver.R
import com.lalocf.wifidriver.motor.Motor
import com.lalocf.wifidriver.motor.Red

class ContrasenaDialog(c: Context, red: Red, guardada: String?, conectar: (String) -> Unit, olvidar: () -> Unit) : Dialog(c, android.R.style.Theme_Material_Dialog_NoActionBar) {
    init {
        val ctx = context
        val aviso = ctx.texto("", 14f, Color.ROJO)
        val campo = EditText(ctx).apply {
            setText(guardada ?: ""); setSelection(text.length); hint = "Contraseña"; textSize = 18f
            setTextColor(Color.TEXTO); setHintTextColor(Color.SUAVE); background = null; isSingleLine = true
            inputType = OCULTA; typeface = Typeface.DEFAULT; filters = arrayOf(InputFilter.LengthFilter(64)); imeOptions = EditorInfo.IME_ACTION_GO
        }
        fun ir() {
            val p = campo.text.toString(); val n = p.toByteArray().size
            if (n < 8 || n > 64) { aviso.text = "Lleva entre 8 y 63 caracteres."; aviso.visibility = View.VISIBLE; return }
            dismiss(); conectar(p)
        }
        campo.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_GO) { ir(); true } else false }
        val caja = ctx.fila {
            background = placa(Color.FONDO, dp(16).toFloat(), Color.LINEA, dp(1)); setPadding(dp(18), 0, dp(6), 0)
            addView(campo, medidas(0, dp(58), 1f))
            var vista = false
            addView(ctx.icono(R.drawable.ic_ojo, Color.SUAVE).apply {
                setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Mostrar contraseña"
                tocable(0, 24) {
                    vista = !vista; val s = campo.selectionStart
                    campo.inputType = if (vista) VISIBLE else OCULTA; campo.typeface = Typeface.DEFAULT; campo.setSelection(s)
                    imageTintList = android.content.res.ColorStateList.valueOf(if (vista) Color.VERDE else Color.SUAVE)
                }
            }, medidas(dp(48), dp(48)))
        }
        val col = ctx.columna {
            setPadding(dp(24), dp(24), dp(24), dp(20)); background = placa(Color.PIEZA, dp(28).toFloat())
            addView(ctx.texto(red.nombre, 22f, Color.TEXTO, true))
            addView(caja, medidas(TODO, JUSTO, arriba = dp(18)))
            aviso.visibility = View.GONE; addView(aviso, medidas(TODO, JUSTO, arriba = dp(8)))
            addView(ctx.texto("La primera vez Android pide permiso de VPN. Así es como las demás apps usan el adaptador: la conexión va directo a tu router.", 14f, Color.SUAVE).apply { setLineSpacing(0f, 1.15f) }, medidas(TODO, JUSTO, arriba = dp(14)))
            addView(ctx.texto("Conectar", 17f, Color.VERDE_TINTA, true).apply { gravity = Gravity.CENTER; tocable(Color.VERDE, 27, 0, 0x33000000) { ir() } }, medidas(TODO, dp(54), arriba = dp(20)))
            if (guardada != null) addView(ctx.texto("Olvidar contraseña", 16f, Color.TEXTO, true).apply { gravity = Gravity.CENTER; tocable(0, 27) { olvidar(); dismiss() } }, medidas(TODO, dp(50), arriba = dp(6)))
        }
        setContentView(col)
        window?.run {
            setBackgroundDrawable(ColorDrawable(0)); setDimAmount(.6f)
            val m = ctx.resources.displayMetrics; setLayout(minOf(m.widthPixels - ctx.dp(24), ctx.dp(460)), JUSTO)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or if (guardada == null) WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE else 0)
        }
        if (guardada == null) campo.requestFocus()
        col.entrar()
    }
    private companion object {
        const val OCULTA = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        const val VISIBLE = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    }
}

/** El registro completo, para poder arreglar a distancia lo que falle con el adaptador real. */
class RegistroView(a: Activity, private val version: String, cerrar: () -> Unit) : LinearLayout(a) {
    private val cuerpo: TextView
    private val alto: ScrollView
    private fun todo() = Motor.cabecera(version) + "\n" + Motor.registro()

    init {
        orientation = VERTICAL; setBackgroundColor(Color.FONDO); isClickable = true
        fun boton(res: Int, d: String, f: () -> Unit) = context.icono(res, Color.TEXTO).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = d; tocable(0, 24) { f() } }
        addView(context.fila {
            addView(boton(R.drawable.ic_atras, "Regresar", cerrar), medidas(dp(48), dp(48)))
            addView(context.texto("Registro", 18f, Color.TEXTO, true), medidas(0, JUSTO, 1f, izq = dp(6)))
            addView(boton(R.drawable.ic_copiar, "Copiar") {
                a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Registro", todo())); Toast.makeText(a, "Registro copiado", Toast.LENGTH_SHORT).show()
            }, medidas(dp(48), dp(48)))
            addView(boton(R.drawable.ic_compartir, "Compartir") {
                a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, todo().takeLast(90_000)), "Compartir registro"))
            }, medidas(dp(48), dp(48)))
        }, medidas(TODO, JUSTO, izq = dp(8), der = dp(8)))
        addView(context.texto("No incluye contraseñas.", 14f, Color.SUAVE), medidas(TODO, JUSTO, izq = dp(24), abajo = dp(8)))
        cuerpo = context.texto(todo(), 12f, Color.SUAVE).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(dp(20), dp(8), dp(20), dp(24)) }
        alto = ScrollView(context).apply { addView(HorizontalScrollView(context).apply { addView(cuerpo) }) }
        addView(alto, medidas(TODO, 0, 1f)); alto.post { alto.fullScroll(View.FOCUS_DOWN) }
    }
    fun margenes(arriba: Int, abajo: Int) = setPadding(0, arriba + dp(6), 0, abajo)
    fun salir(f: () -> Unit) { animate().alpha(0f).translationY(dp(14).toFloat()).setStartDelay(0).setDuration(180).withEndAction(f).start() }
}

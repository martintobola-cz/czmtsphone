package cz.mts.phone.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import cz.mts.base.extensions.appLocaleCountry
import cz.mts.base.extensions.getDialogButtonColor
import cz.mts.base.extensions.getProperBackgroundColor
import cz.mts.base.extensions.getProperTextColor
import cz.mts.base.helpers.PhoneNumberHelper.numberForRecents
import cz.mts.base.views.MyAppCompatCheckbox
import cz.mts.phone.R
import cz.mts.phone.models.PhonePickerItem
import cz.mts.base.extensions.baseConfig as config

class SelectNumbersAdapter(
    private val items: List<PhonePickerItem>,
    private val allowMultipleNumbersPerContact: Boolean
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_NUMBER = 1
        private const val VIEW_TYPE_EMAIL = 2
    }

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is PhonePickerItem.Header -> VIEW_TYPE_HEADER
            is PhonePickerItem.Number -> VIEW_TYPE_NUMBER
            is PhonePickerItem.Email -> VIEW_TYPE_EMAIL
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)

        return when (viewType) {
            VIEW_TYPE_HEADER -> {
                val view = inflater.inflate(
                    R.layout.item_phone_picker_header,
                    parent,
                    false
                )
                HeaderViewHolder(view)
            }

            VIEW_TYPE_NUMBER -> {
                val view = inflater.inflate(
                    R.layout.item_phone_picker_number,
                    parent,
                    false
                )
                NumberViewHolder(view)
            }

            VIEW_TYPE_EMAIL -> {
                // e-mail řádek používá stejný layout jako číslo
                val view = inflater.inflate(
                    R.layout.item_phone_picker_number,
                    parent,
                    false
                )
                EmailViewHolder(view)
            }

            else -> error("Unknown viewType $viewType")
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val context = holder.itemView.context
        val textColor = context.getProperTextColor()
        val backgroundColor = context.getProperBackgroundColor()
        // při primary == background vrátí barvu textu, stejně jako tlačítka dialogu
        val accentColor = context.getDialogButtonColor()
        val format = context.config.formatPhoneNumbers

        when (val item = items[position]) {

            is PhonePickerItem.Header -> {
                (holder as HeaderViewHolder).bind(item, textColor)
            }

            is PhonePickerItem.Number -> {
                (holder as NumberViewHolder).bind(item, textColor, accentColor, backgroundColor, format, context.appLocaleCountry())
            }

            is PhonePickerItem.Email -> {
                (holder as EmailViewHolder).bind(item, textColor, accentColor, backgroundColor)
            }
        }
    }



    private class HeaderViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.contactName)

        fun bind(item: PhonePickerItem.Header, textColor: Int) {
            name.text = item.contactName
            name.setTextColor(textColor)
        }

    }

    private inner class NumberViewHolder(view: View) : RecyclerView.ViewHolder(view) {

        val checkBox: MyAppCompatCheckbox = view.findViewById(R.id.checkbox)
        val phoneType: TextView = view.findViewById(R.id.phoneType)
        val phoneNumber: TextView = view.findViewById(R.id.phoneNumber)

        fun bind(
            item: PhonePickerItem.Number,
            textColor: Int,
            accentColor: Int,
            backgroundColor: Int,
            format: Boolean,
            region: String
        ) {

            phoneType.text = item.type.label
            phoneNumber.text = numberForRecents(item.phone.value, format, region)
            phoneType.setTextColor(textColor)
            phoneNumber.setTextColor(textColor)
            checkBox.setColors(textColor, accentColor, backgroundColor)

            // nutné kvůli recyclingu
            checkBox.setOnCheckedChangeListener(null)
            checkBox.isChecked = item.isSelected

            checkBox.setOnCheckedChangeListener { _, checked ->
                if (item.isSelected == checked) return@setOnCheckedChangeListener

                item.isSelected = checked

                if (checked && !allowMultipleNumbersPerContact) {
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        findHeaderPositionFor(pos)?.let {
                            uncheckOtherOptions(it, item)
                        }
                    }
                }
            }



            // klik na celý řádek
            itemView.setOnClickListener {
                checkBox.toggle()
            }
        }
    }

    private inner class EmailViewHolder(view: View) : RecyclerView.ViewHolder(view) {

        val checkBox: MyAppCompatCheckbox = view.findViewById(R.id.checkbox)
        val typeText: TextView = view.findViewById(R.id.phoneType)
        val addressText: TextView = view.findViewById(R.id.phoneNumber)

        fun bind(
            item: PhonePickerItem.Email,
            textColor: Int,
            accentColor: Int,
            backgroundColor: Int
        ) {
            // u e-mailu se zobrazuje jen adresa, typ (domů/práce...) a oddělovač se skryjí;
            // hodnota item.typeLabel zůstává v modelu pro budoucí použití
            typeText.visibility = View.INVISIBLE
            addressText.text = item.address
            addressText.setTextColor(textColor)
            checkBox.setColors(textColor, accentColor, backgroundColor)

            // nutné kvůli recyclingu
            checkBox.setOnCheckedChangeListener(null)
            checkBox.isChecked = item.isSelected

            checkBox.setOnCheckedChangeListener { _, checked ->
                if (item.isSelected == checked) return@setOnCheckedChangeListener

                item.isSelected = checked

                if (checked && !allowMultipleNumbersPerContact) {
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        findHeaderPositionFor(pos)?.let {
                            uncheckOtherOptions(it, item)
                        }
                    }
                }
            }

            itemView.setOnClickListener {
                checkBox.toggle()
            }
        }
    }

    private fun findHeaderPositionFor(position: Int): Int? {
        for (i in position downTo 0) {
            if (items[i] is PhonePickerItem.Header) return i
        }
        return null
    }

    /**
     * Odznačí všechny ostatní možnosti (čísla i e-maily) u stejného kontaktu.
     */
    private fun uncheckOtherOptions(
        headerPos: Int,
        exceptItem: PhonePickerItem
    ) {
        var i = headerPos + 1
        while (i < items.size && items[i] !is PhonePickerItem.Header) {
            val other = items[i]
            if (other !== exceptItem) {
                when (other) {
                    is PhonePickerItem.Number -> if (other.isSelected) {
                        other.isSelected = false
                        notifyItemChanged(i)
                    }
                    is PhonePickerItem.Email -> if (other.isSelected) {
                        other.isSelected = false
                        notifyItemChanged(i)
                    }
                    is PhonePickerItem.Header -> Unit
                }
            }
            i++
        }
    }

}

package com.personal.fintrack.data

import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.AccountType
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.CategoryType

/** Colour palette used for categories and accounts (readable on dark and light backgrounds). */
val PALETTE: List<Long> = listOf(
    0xFFF87171, 0xFFFB923C, 0xFFFBBF24, 0xFFA3E635, 0xFF4ADE80, 0xFF2DD4BF,
    0xFF22D3EE, 0xFF60A5FA, 0xFF818CF8, 0xFFA78BFA, 0xFFE879F9, 0xFFF472B6,
    0xFF94A3B8, 0xFFD6A06B,
)

object Defaults {
    /** The user's known accounts (see PLAN.md §2). Editable in the app. */
    fun accounts(): List<Account> = listOf(
        Account(name = "SBI", type = AccountType.BANK, institution = "SBI", color = 0xFF60A5FA, sortOrder = 1, isReserved = true),
        Account(name = "HDFC Bank", type = AccountType.BANK, institution = "HDFC", color = 0xFF818CF8, sortOrder = 2),
        Account(name = "slice Savings", type = AccountType.BANK, institution = "slice", color = 0xFFF472B6, sortOrder = 3),
        Account(name = "HDFC Pixel Play", type = AccountType.CREDIT_CARD, institution = "HDFC", color = 0xFFA78BFA, sortOrder = 4),
        Account(name = "slice Credit", type = AccountType.CREDIT_LINE, institution = "slice", color = 0xFFE879F9, sortOrder = 5),
        Account(name = "Cash", type = AccountType.CASH, color = 0xFF4ADE80, sortOrder = 6),
    )

    fun categories(): List<Category> {
        val expense = listOf(
            "🍔" to "Food & Dining",
            "🛒" to "Groceries",
            "🚕" to "Travel",
            "⛽" to "Fuel",
            "💡" to "Bills & Utilities",
            "🏠" to "Rent",
            "🛍️" to "Shopping",
            "🎬" to "Entertainment",
            "💊" to "Health",
            "📚" to "Education",
            "💇" to "Personal Care",
            "📱" to "Recharge & Subscriptions",
            "🎁" to "Gifts",
            "👥" to "Paid to People",
            "🏦" to "EMI & Loans",
            "🛡️" to "Insurance",
            "📈" to "Investments",
            "❓" to "Other",
        )
        val income = listOf(
            "💰" to "Salary",
            "🎉" to "Cashback & Rewards",
            "💸" to "Received from People",
            "📊" to "Interest & Dividends",
            "➕" to "Other Income",
        )
        return expense.mapIndexed { i, (icon, name) ->
            Category(
                name = name, icon = icon, color = PALETTE[i % PALETTE.size],
                type = CategoryType.EXPENSE, sortOrder = i,
                excludedFromSpend = name == "Investments",
            )
        } + income.mapIndexed { i, (icon, name) ->
            Category(name = name, icon = icon, color = PALETTE[(i + 4) % PALETTE.size], type = CategoryType.INCOME, sortOrder = i)
        }
    }
}

package com.example.bookstore.giftcards

import com.example.bookstore.Money

/** A gift card's code, as printed on its back: `GC-1234-5678`. */
data class GiftCardCode(val value: String)

data class GiftCard(val code: GiftCardCode, val balance: Money)

/** What the buyer wrote on the card. */
data class GiftMessage(val text: String)

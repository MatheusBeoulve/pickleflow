# language: pt
funcionalidade: Loja Localizada

  contexto:
    dado a stocked item SKU-1
    e a customer note "rápido"

  regra: Regras em Português

    cenário: Compra Simples
      quando the customer buys SKU-1
      então the order is confirmed
      mas the receipt includes SKU-1

    esquema do cenário: Lote
      dado a stocked item <sku>
      então the receipt includes <sku>

      exemplos:
        | sku   |
        | SKU-2 |

# language: es
Característica: Tienda Española

  Escenario: Compra Rápida
    Dado a stocked item SKU-3
    Cuando the customer buys SKU-3
    Entonces the order is confirmed

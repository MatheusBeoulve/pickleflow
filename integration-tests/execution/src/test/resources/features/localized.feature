# language: pt
Funcionalidade: Catálogo Localizado

  Contexto:
    Dado a configured tenant acme

  Cenário: Pedido em Português
    Dado the shopper checks out SKU-701
    Quando adding customer note "rápido"
    Então only one item SKU-701 is in the scenario cart

# language: es
Característica: Tienda Española

  Escenario: Pedido en Español
    Dado a configured tenant acme
    Y the shopper checks out SKU-702
    Cuando adding customer note "rápido"
    Entonces only one item SKU-702 is in the scenario cart

# language: es
Característica: Comprar en la librería

  Escenario: Una lectora compra dos ejemplares de una novela
    Dado que la librería vende "Rayuela" a 18.50 EUR
    Cuando añado 2 ejemplares de "Rayuela" al carrito
    Entonces el total del carrito es 37.00 EUR

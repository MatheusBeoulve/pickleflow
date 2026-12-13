# language: fr
# extended: true
@Owner(team = "payments")
Fonctionnalité: Paiement

  @Réessayer(maxAttempts = 3)
  Scénario: Payer par carte
    Soit un panier de 2 articles
    Quand je paie par carte
    Alors la commande est confirmée

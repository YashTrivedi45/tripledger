/**
 * Finance module: Expenses, splits, common fund, double-entry ledger, balances, reconciliation and settlement. The only module that posts ledger journals.
 *
 * <p>Layers: {@code api} (REST resources and DTOs), {@code application} (use cases), {@code domain} (framework-free
 * business rules), {@code infrastructure} (MongoDB repositories and external clients). Boundaries are enforced by
 * the architecture-tests module.
 */
package app.tripledger.finance;

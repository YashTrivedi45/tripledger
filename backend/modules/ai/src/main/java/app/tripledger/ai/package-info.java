/**
 * Ai module: Natural-language transaction extraction, member resolution and clarifications. Produces proposals only; never writes financial records.
 *
 * <p>Layers: {@code api} (REST resources and DTOs), {@code application} (use cases), {@code domain} (framework-free
 * business rules), {@code infrastructure} (MongoDB repositories and external clients). Boundaries are enforced by
 * the architecture-tests module.
 */
package app.tripledger.ai;

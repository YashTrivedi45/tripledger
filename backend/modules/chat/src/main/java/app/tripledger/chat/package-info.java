/**
 * Chat module: Group chat persistence, edits and deletions with history, real-time delivery over WebSocket.
 *
 * <p>Layers: {@code api} (REST resources and DTOs), {@code application} (use cases), {@code domain} (framework-free
 * business rules), {@code infrastructure} (MongoDB repositories and external clients). Boundaries are enforced by
 * the architecture-tests module.
 */
package app.tripledger.chat;

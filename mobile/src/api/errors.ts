import { z } from 'zod';

/** RFC 9457 problem body returned by the TripLedger API (application/problem+json). */
export const ProblemSchema = z
  .object({
    type: z.string().optional(),
    title: z.string().optional(),
    status: z.number().optional(),
    detail: z.string().optional(),
    instance: z.string().optional(),
    code: z.string().optional(),
    errorId: z.string().optional(),
    field: z.string().optional(),
    violations: z.array(z.object({ field: z.string(), message: z.string() })).optional(),
  })
  .passthrough();

export type Problem = z.infer<typeof ProblemSchema>;

export type ApiErrorKind = 'http' | 'network' | 'timeout' | 'invalid-response';

/** Single error type for everything the API layer can fail with, so screens handle errors uniformly. */
export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status?: number;
  readonly problem?: Problem;

  constructor(kind: ApiErrorKind, message: string, opts: { status?: number; problem?: Problem } = {}) {
    super(message);
    this.name = 'ApiError';
    this.kind = kind;
    this.status = opts.status;
    this.problem = opts.problem;
  }

  get code(): string | undefined {
    return this.problem?.code;
  }

  /** Machine-readable reason some conflicts carry (e.g. "display-name-taken"). */
  get reason(): string | undefined {
    const reason = this.problem?.reason;
    return typeof reason === 'string' ? reason : undefined;
  }

  /** First validation message for a request field, if the server rejected it. */
  fieldError(field: string): string | undefined {
    if (this.problem?.field === field && this.problem.detail) return this.problem.detail;
    return this.problem?.violations?.find((v) => v.field === field)?.message;
  }

  /** Message safe to show to the user. */
  get userMessage(): string {
    switch (this.kind) {
      case 'network':
        return 'You appear to be offline. Check your connection and try again.';
      case 'timeout':
        return 'The server took too long to respond. Please try again.';
      case 'invalid-response':
        return 'Received an unexpected response from the server.';
      default:
        return this.problem?.detail ?? this.problem?.title ?? 'Something went wrong.';
    }
  }
}

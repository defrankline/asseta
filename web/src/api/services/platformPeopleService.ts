import { array, object, string, type Schema } from 'yup';
import { apiClient } from '../client';
import type { MemberDto, PasswordResetDto, PlatformResetIn, ResetEmailSentDto } from '../types';
import { parseResponse } from '../validation';
import { memberSchema } from './mandateSchemas';

const members = array(memberSchema).required();
const emailSentSchema: Schema<ResetEmailSentDto> = object({ email: string().required() });
const passwordSchema: Schema<PasswordResetDto> = object({
  temporary_password: string().required(),
});

const base = (tenantId: string) => `/platform/tenants/${encodeURIComponent(tenantId)}/members`;
const member = (tenantId: string, userId: string) =>
  `${base(tenantId)}/${encodeURIComponent(userId)}`;

/** A company's people seen from the platform console, and the platform's password help for them. */
export const platformPeopleService = {
  /** GET /platform/tenants/{tenant}/members (listPlatformTenantMembers): active and deactivated. */
  async list(tenantId: string, signal?: AbortSignal): Promise<MemberDto[]> {
    const data = await apiClient.get<unknown>(base(tenantId), {
      params: { status: 'ALL' },
      ...(signal ? { signal } : {}),
    });
    return parseResponse(members, data, 'members');
  },
  /** POST …/password-reset-email: the person is e-mailed a link to choose a new password. */
  async emailResetLink(
    tenantId: string,
    userId: string,
    body: PlatformResetIn,
    idempotencyKey: string,
  ): Promise<ResetEmailSentDto> {
    const data = await apiClient.post<unknown>(
      `${member(tenantId, userId)}/password-reset-email`,
      body,
      { idempotencyKey },
    );
    return parseResponse(emailSentSchema, data, 'reset e-mail');
  },
  /** POST …/reset-password: a one-time password, shown once; the person is signed out everywhere. */
  async temporaryPassword(
    tenantId: string,
    userId: string,
    body: PlatformResetIn,
    idempotencyKey: string,
  ): Promise<PasswordResetDto> {
    const data = await apiClient.post<unknown>(`${member(tenantId, userId)}/reset-password`, body, {
      idempotencyKey,
    });
    return parseResponse(passwordSchema, data, 'password');
  },
};

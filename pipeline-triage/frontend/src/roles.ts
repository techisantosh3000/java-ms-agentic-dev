/** Used only to decide what to show: the BFF and the services enforce the roles. */
/** ADMIN includes ENGINEER, as in the services' role hierarchy. */
export function isEngineer(roles: string[]): boolean {
  return roles.includes('ENGINEER') || roles.includes('ADMIN');
}

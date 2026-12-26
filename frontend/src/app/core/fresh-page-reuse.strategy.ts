import { ActivatedRouteSnapshot, BaseRouteReuseStrategy } from '@angular/router';

/**
 * Opens another project or service as a new page. The router would keep the current page and only change its
 * parameters, leaving the previous one's data and unsaved edits in it.
 */
export class FreshPageReuseStrategy extends BaseRouteReuseStrategy {
  override shouldReuseRoute(future: ActivatedRouteSnapshot, current: ActivatedRouteSnapshot): boolean {
    const before = Object.entries(current.params);
    return super.shouldReuseRoute(future, current)
      && before.length === Object.keys(future.params).length
      && before.every(([name, value]) => future.params[name] === value);
  }
}

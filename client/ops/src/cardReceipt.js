// 旧派发接口只返回余额。复核接口必须明确标记决定和原请求号。
export function readCardReceipt(result, requestId, acceptLegacy = false) {
  if (
    acceptLegacy &&
    result &&
    result.status === undefined &&
    Number.isInteger(result.balance)
  )
    return { ...result, status: "issued", requestId };

  const credited =
    ["issued", "approved"].includes(result?.status) &&
    Number.isInteger(result.balance);
  const unpaid =
    ["pending", "rejected"].includes(result?.status) && result.balance == null;
  if (result?.requestId !== requestId || (!credited && !unpaid))
    throw Error("未收到有效派卡回执，请保留原参数重试。请求号 " + requestId);
  return result;
}

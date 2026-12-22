package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.orderIdDao;
import com.hypergryph.arknights.core.function.SaveCall;
import com.hypergryph.arknights.core.work.getProduct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Objects;

/**
 * The other names the game and its payment window use for the free orders of {@link pay}: a second version of
 * "create order", the product lists, the App Store steps and buying Originite Prime straight from the shop.
 */
@RestController
public class payExtra {

    private static final String JSON = "application/json;charset=UTF-8";

    @Autowired
    private pay payController;
    @Autowired
    private users usersController;

    /** Same order as /pay/createOrder, only the details are called signParams here. */
    @PostMapping(value = "/pay/createOrderV2", produces = JSON)
    public JSONObject createOrderV2(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletResponse response, HttpServletRequest request) {
        JSONObject made = payController.createOrder(secret, body, response, request);
        if (made.containsKey("extension")) {
            made.put("signParams", made.remove("extension"));
            made.put("orderIdList", new JSONArray());
            made.put("errMsg", "");
        }
        return made;
    }

    @RequestMapping(value = "/pay/getAllProductList", produces = JSON)
    public JSONObject getAllProductList() {
        return ArknightsApplication.AllProductList;
    }

    @RequestMapping(value = "/pay/v1/get_all_product_list", produces = JSON)
    public JSONObject getAllProductListV1() {
        JSONArray out = new JSONArray();
        JSONArray all = ArknightsApplication.AllProductList == null ? null
                : ArknightsApplication.AllProductList.getJSONArray("productList");
        for (int i = 0; all != null && i < all.size(); i++) {
            JSONObject p = all.getJSONObject(i);
            JSONObject one = new JSONObject(true);
            one.put("storeId", p.getString("store_id"));
            one.put("productCode", p.getString("product_id"));
            one.put("channelProductCode", p.getString("channel_product_id"));
            one.put("name", p.getString("name"));
            one.put("desc", p.getString("desc"));
            one.put("price", p.getIntValue("price"));
            out.add(one);
        }
        JSONObject data = new JSONObject(true);
        data.put("productList", out);
        return sdkReply(0, "OK", data);
    }

    /** payState 3 = paid, 4 = no such order */
    @PostMapping(value = "/pay/confirmOrderState", produces = JSON)
    public JSONObject confirmOrderState(@RequestHeader(value = "secret", required = false) String secret,
                                        @RequestBody(required = false) JSONObject body,
                                        HttpServletRequest request, HttpServletResponse response) {
        JSONObject checked = payController.checkOrderV2(secret, body, null, request, response);
        JSONObject out = new JSONObject(true);
        out.put("payState", checked.getIntValue("status") == 0 ? 3 : 4);
        return out;
    }

    @PostMapping(value = "/pay/order/v1/check", produces = JSON)
    public JSONObject checkOrder(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body,
                                 HttpServletRequest request, HttpServletResponse response) {
        return payController.checkOrderV2(secret, body, null, request, response);
    }

    @PostMapping(value = "/pay/order/v1/create", produces = JSON)
    public JSONObject createPayment(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest request, HttpServletResponse response) {
        return usersController.createAppProduct(body == null ? new JSONObject() : body, response, request);
    }

    /** iPhone: the order is known already, the App Store step only repeats its number. */
    @PostMapping(value = "/pay/createOrderAppstore", produces = JSON)
    public JSONObject createOrderAppstore(@RequestBody(required = false) JSONObject body) {
        String orderId = body == null ? null : body.getString("orderId");
        JSONObject order = ownOrder(body, orderId);
        JSONObject out = new JSONObject(true);
        out.put("err", order == null ? "order not found" : "");
        out.put("orderId", order == null ? "" : orderId);
        out.put("appUsername", "");
        return out;
    }

    /** iPhone: nothing was paid, so there is no receipt to check; the order counts as paid. */
    @PostMapping(value = "/pay/confirmOrderAppstoreNew", produces = JSON)
    public JSONObject confirmOrderAppstore(@RequestBody(required = false) JSONObject body) {
        String orderId = body == null ? null : body.getString("curOrderId");
        boolean known = ownOrder(body, orderId) != null;
        if (known) {
            markPaid(orderId);
        }
        JSONObject out = new JSONObject(true);
        out.put("status", known ? 0 : 1);
        return out;
    }

    /** Buys Originite Prime in one step: makes the free order, marks it paid, hands it out. */
    @PostMapping(value = "/shop/buyCashGood", produces = JSON)
    public JSONObject buyCashGood(@RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody(required = false) JSONObject body,
                                  HttpServletResponse response, HttpServletRequest request) {
        String goodId = body == null ? null : body.getString("goodId");
        int storeId = storeOf(goodId);
        if (storeId < 0) {
            return SaveCall.error(1, "unknown good");
        }
        JSONObject order = new JSONObject(true);
        order.put("storeId", storeId);
        order.put("goodId", goodId);
        JSONObject made = payController.createOrder(secret, order, response, request);
        String orderId = made.getString("orderId");
        if (orderId == null) {
            return made;
        }
        markPaid(orderId);
        order = new JSONObject(true);
        order.put("orderId", orderId);
        JSONObject got = payController.confirmOrder(secret, order, response, request);
        JSONObject items = got.getJSONObject("receiveItems");
        got.put("items", items == null ? new JSONArray() : items.getJSONArray("items"));
        return got;
    }

    private static int storeOf(String goodId) {
        JSONArray all = ArknightsApplication.AllProductList == null ? null
                : ArknightsApplication.AllProductList.getJSONArray("productList");
        for (int i = 0; goodId != null && all != null && i < all.size(); i++) {
            JSONObject p = all.getJSONObject(i);
            JSONObject cash = getProduct.getCashGood(p.getString("product_id"));
            if (cash != null && Objects.equals(cash.getString("goodId"), goodId)) {
                return p.getIntValue("store_id");
            }
        }
        return -1;
    }

    private static JSONObject ownOrder(JSONObject body, String orderId) {
        String token = body == null ? null : body.getString("token");
        JSONObject order = token == null || orderId == null ? null : orderIdDao.queryAllByOrderId(orderId);
        return order != null && Objects.equals(orderIdDao.owner(token), order.getString("secret")) ? order : null;
    }

    private static void markPaid(String orderId) {
        for (int i = 0; i < 100 && orderIdDao.queryAllByOrderId(orderId).getIntValue("times") < pay.requiredTimes(); i++) {
            orderIdDao.updateTimes(orderId);
        }
    }

    private static JSONObject sdkReply(int status, String msg, Object data) {
        JSONObject out = new JSONObject(true);
        out.put("status", status);
        out.put("msg", msg);
        out.put("type", "A");
        out.put("data", data);
        return out;
    }
}
